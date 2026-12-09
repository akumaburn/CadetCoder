package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.patch.PatchApply;
import com.eonmux.cadetcoder.patch.PatchKind;
import com.eonmux.cadetcoder.patch.PatchedFile;
import com.eonmux.cadetcoder.util.AtomicFileWrite;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * What a patch comes to, file by file, worked out before any file is written.
 *
 * <p>Either every file of the patch has somewhere to go, and {@link #changes()} says what each one
 * will hold, or one of them does not, and {@link #refusal()} says which and why. A patch is one
 * change, so there is no third answer in which some files fit.</p>
 *
 * <h2>Why a file named twice is worked out once</h2>
 *
 * <p>A patch may carry two header pairs for the same file, which is what several differs write for
 * a change with a rename or a mode line between its parts. Working each section out against the
 * file as it is on disk and then writing them in turn leaves only the last section's work: the first
 * section's changes are computed, reported and thrown away. Each section after the first is worked
 * out against what the sections before it decided the file holds, and the file is written once.</p>
 *
 * <p>Immutable.</p>
 */
final class PatchPlan {

    private final List<Intended> changes;
    private final String         refusal;

    private PatchPlan(List<Intended> changes, String refusal) {
        this.changes = List.copyOf(changes);
        this.refusal = refusal;
    }

    /**
     * Works out every file of a patch, in order, and stops at the first that cannot be changed.
     *
     * @param files       what the patch changes
     * @param notWritable why a file may not be written, or {@code null} when it may; a file the
     *                    rules hold is put to the person by the command that asks, and a dry run
     *                    asks nobody
     * @param reads       the files the session has seen, which a file the patch changes must be
     *                    among
     * @return the plan, refused when any one file cannot be changed
     */
    static PatchPlan workOut(List<PatchedFile> files, Function<Path, String> notWritable,
                             ReadBeforeEdit reads) {
        Map<Path, Intended> intended = new LinkedHashMap<>();
        for (PatchedFile file : files) {
            Path   target  = ProjectFile.at(file.path());
            String refused = refusalOf(file, target, notWritable, reads);
            // Keyed by the resolved path, so a second section naming the same file continues from
            // what the first one left rather than from what is still on disk.
            Worked one = refused != null ? Worked.cannot(refused)
                                         : worked(file, target, intended.get(target));
            if (one.refusal() != null) {
                return new PatchPlan(List.of(), file.path() + ": " + one.refusal());
            }
            intended.put(target, one.change());
        }
        return new PatchPlan(new ArrayList<>(intended.values()), null);
    }

    /** Whether one of the files cannot be changed, which leaves the whole patch unapplied. */
    boolean isRefused() {
        return refusal != null;
    }

    /** Which file cannot be changed and why, or {@code null} when every file can. */
    String refusal() {
        return refusal;
    }

    /** Every file's change, in the order the patch first names each file; empty when refused. */
    List<Intended> changes() {
        return changes;
    }

    /** Why the patch may not change this file at all, or {@code null} when it may. */
    private static String refusalOf(PatchedFile file, Path target,
                                    Function<Path, String> notWritable, ReadBeforeEdit reads) {
        String why = notWritable.apply(target);
        if (why != null || file.kind() == PatchKind.CREATE) {
            return why;
        }
        // A hunk is context lines plus changes, and a model that has not read the file writes those
        // context lines from memory: the hunk does not fit, and the turn is spent on a patch that
        // changed nothing. A file the patch CREATES is exempt, there being nothing to have read.
        // See ReadBeforeEdit.
        return reads.reasonNotToChange(target, "patch");
    }

    private static Worked worked(PatchedFile file, Path target, Intended sofar) {
        return switch (file.kind()) {
            case CREATE -> created(file, target, sofar);
            case DELETE -> removed(file, target, sofar);
            case MODIFY -> modified(file, target, sofar);
        };
    }

    /** A file the patch adds. */
    private static Worked created(PatchedFile file, Path target, Intended sofar) {
        PatchApply.Result wholeFile = PatchApply.to("", file.hunks());
        if (!wholeFile.applied()) {
            return Worked.cannot(wholeFile.reason());
        }
        boolean standingThere = sofar == null ? Files.exists(target) : sofar.text() != null;
        if (standingThere) {
            return inTheWay(wholeFile.text(),
                            sofar == null ? currentTextOf(target) : sofar.text());
        }
        return Worked.as(new Intended(target, sofar != null && sofar.wasThere(), wholeFile.text(),
                                      alsoReported(sofar, wholeFile.offsets())));
    }

    /** Why a file the patch adds cannot be added over whatever is standing in its place. */
    private static Worked inTheWay(String wanted, String standing) {
        if (wanted.equals(standing)) {
            return Worked.cannot("It is already applied: the file is already exactly what the patch"
                                 + " adds.");
        }
        return Worked.cannot("It already exists and holds something else. A patch that adds a file"
                             + " will not replace one.");
    }

    /** A file the patch removes. */
    private static Worked removed(PatchedFile file, Path target, Intended sofar) {
        boolean gone = sofar == null ? !Files.exists(target) : sofar.text() == null;
        if (gone) {
            return Worked.cannot("It is already applied: the file is already gone.");
        }
        String current = sofar == null ? currentTextOf(target) : sofar.text();
        if (current == null) {
            return Worked.cannot("It could not be read, so there is no telling whether the patch"
                                 + " fits.");
        }
        PatchApply.Result emptied = PatchApply.to(current, file.hunks());
        if (!emptied.applied()) {
            return Worked.cannot(emptied.reason());
        }
        if (!emptied.text().isEmpty()) {
            // The headers say the file goes and the hunks do not account for all of it. Deleting
            // anyway would discard lines nobody wrote a patch for.
            return Worked.cannot("The patch removes the file but does not account for all of its"
                                 + " lines. Nothing was deleted.");
        }
        return Worked.as(new Intended(target, sofar == null || sofar.wasThere(), null,
                                      alsoReported(sofar, emptied.offsets())));
    }

    /** A file the patch edits. */
    private static Worked modified(PatchedFile file, Path target, Intended sofar) {
        if (sofar == null && !Files.isRegularFile(target)) {
            return Worked.cannot("There is no such file to patch.");
        }
        if (sofar != null && sofar.text() == null) {
            return Worked.cannot("An earlier part of this patch removes the file, so there is"
                                 + " nothing left here to edit.");
        }
        String current = sofar == null ? currentTextOf(target) : sofar.text();
        if (current == null) {
            return Worked.cannot("It could not be read.");
        }
        PatchApply.Result applied = PatchApply.to(current, file.hunks());
        if (!applied.applied()) {
            return Worked.cannot(applied.reason());
        }
        return Worked.as(new Intended(target, sofar == null || sofar.wasThere(), applied.text(),
                                      alsoReported(sofar, applied.offsets())));
    }

    /** Everything said about where this file's hunks went, the earlier sections included. */
    private static List<String> alsoReported(Intended sofar, List<String> offsets) {
        if (sofar == null || sofar.offsets().isEmpty()) {
            return offsets;
        }
        List<String> all = new ArrayList<>(sofar.offsets());
        all.addAll(offsets);
        return all;
    }

    /**
     * The text of a file the patch changes, or {@code null} when it cannot be read. Every caller
     * turns the {@code null} into the reason the patch is refused.
     */
    private static String currentTextOf(Path target) {
        try {
            return Files.readString(target, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            return null;
        }
    }

    /** One file's change, or why it cannot be made: exactly one of the two is set. */
    private record Worked(Intended change, String refusal) {

        static Worked as(Intended change) {
            return new Worked(change, null);
        }

        static Worked cannot(String why) {
            return new Worked(null, why);
        }
    }

    /**
     * One file's change, worked out and not yet made.
     *
     * <h2>Why the state is held rather than the kind of change</h2>
     *
     * <p>A patch may name the same file in more than one section, and each section after the first
     * has to start from what the ones before it left. Holding what the file will end up saying --
     * {@code null} when it ends up gone -- is what the next section reads, and keeps the writes at
     * one per file however many sections named it.</p>
     *
     * @param target   the file
     * @param wasThere whether the file was there before the patch, which is what decides whether
     *                 this reads as adding a file or as editing one
     * @param text     what it should say afterwards, or {@code null} when the patch removes it
     * @param offsets  where any of its hunks went in other than where the patch said
     */
    record Intended(Path target, boolean wasThere, String text, List<String> offsets) {

        Intended {
            offsets = List.copyOf(offsets);
        }

        /**
         * Makes the change.
         *
         * @param reads the files the session has seen, which a file written is added to
         * @throws IOException when the file cannot be written or removed
         */
        void carryOut(ReadBeforeEdit reads) throws IOException {
            if (text == null) {
                Files.deleteIfExists(target);
                return;
            }
            Path holding = target.getParent();
            if (!wasThere && holding != null) {
                Files.createDirectories(holding);
            }
            AtomicFileWrite.writeString(target, text);
            // Having written it, the run knows what is in it; see ReadBeforeEdit.
            reads.sawContents(target);
        }

        /** What this does, as a verb a sentence can be built round. */
        String verb() {
            if (text == null) {
                return "remove";
            }
            return wasThere ? "patch" : "add";
        }

        /** The file, as a person would name it. */
        String name() {
            return target.getFileName() == null ? target.toString()
                                                : target.getFileName().toString();
        }
    }
}
