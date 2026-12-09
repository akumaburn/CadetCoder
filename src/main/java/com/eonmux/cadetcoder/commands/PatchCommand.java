package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.patch.PatchParse;
import com.eonmux.cadetcoder.patch.PatchedFile;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import picocli.CommandLine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Applying a unified diff to the files it names.
 *
 * <h2>Why this exists</h2>
 *
 * <p>A model that knows what change it wants writes a unified diff without being asked, because
 * that is the format it has seen most of. Without this, the change has to be restated as a
 * SEARCH/REPLACE block or as a whole rewritten file, and a whole file rewritten from memory loses
 * whatever the model did not think to repeat.</p>
 *
 * <h2>Why every file is worked out before any file is written</h2>
 *
 * <p>A patch is one change. Writing the first two files and then finding the third does not fit
 * leaves the project in a state nobody wrote and nobody asked for, and the caller cannot tell from
 * the result which files went in. So every file is read and every hunk placed first; the writes
 * happen only once all of them have somewhere to go. That covers files the patch adds and files it
 * removes as well as files it edits.</p>
 *
 * <h2>Why there is no confirmation question</h2>
 *
 * <p>{@code edit} asks one because it worked the change out itself and the caller has not seen it.
 * A patch is the opposite: the caller wrote out every line, including the exact lines each file is
 * expected to hold, and the patch is refused unless the file still holds them. That is a stronger
 * check than {@code write} makes, and {@code --dry-run} is the preview. So nothing here is applied
 * that the caller did not already state in full.</p>
 *
 * <p>Keeps no state of its own between invocations: what one patch comes to lives in the
 * {@link PatchPlan} that invocation works out.</p>
 */
@CommandLine.Command (name = "patch", description = "Apply a unified diff to the files it names")
public final class PatchCommand extends LoggingCommandSupport implements CommandRegistry.Command {

    /** Options that take a value, so {@code --flag=value} and {@code --flag value} both work. */
    private static final Set<String> VALUED = Set.of("-f", "--file");

    private static final Set<String> DRY_RUN = Set.of("-n", "--dry-run");

    /** The run's safety policy, which every file this command opens is put to. */
    private final Safeguards     safeguards;

    /** The files the session has seen, which a file the patch changes must be among. */
    private final ReadBeforeEdit reads;

    /**
     * @param safeguards the run's safety policy, which every file this command opens is put to
     * @param reads      the files the session has seen, which a file the patch changes must be
     *                   among and a file it writes joins
     */
    public PatchCommand(Safeguards safeguards, ReadBeforeEdit reads) {
        this.safeguards = Objects.requireNonNull(safeguards, "safeguards");
        this.reads      = Objects.requireNonNull(reads, "reads");
    }

    @Override
    public int execute(String[] args) {
        try {
            startCommandLogging("patch", args);
            return run(Options.read(CommandOptions.expandInlineValues(args, VALUED)));
        } catch (InvalidPathException unusable) {
            logErrorQuietly("execute", "patch failed", unusable);
            OutputFormatter.printError("Could not apply the patch: " + unusable.getMessage());
            return finish(1);
        }
    }

    private int run(Options options) {
        if (options.patchText == null && options.patchFile == null) {
            return refuse("No patch was given.");
        }
        if (!options.dryRun && safeguards.readOnly().isEnabled()) {
            safeguards.readOnly().refuse("apply a patch");
            return finish(1);
        }
        String text = options.patchText != null ? options.patchText : fromFile(options.patchFile);
        if (text == null) {
            return finish(1);
        }
        List<PatchedFile> files;
        try {
            files = PatchParse.read(text);
        } catch (IllegalArgumentException malformed) {
            return refusedOutright(malformed.getMessage());
        }
        if (files.isEmpty()) {
            return refuse("That is no patch. A patch has a --- and +++ header pair and at "
                          + "least one @@ hunk.");
        }
        return options.dryRun ? preview(files) : apply(files);
    }

    /** Works out every file and says what applying the patch would do, writing nothing. */
    private int preview(List<PatchedFile> files) {
        // A dry run asks nobody: it writes nothing, so a yes would allow nothing.
        PatchPlan plan = PatchPlan.workOut(
                files, target -> ProjectFile.reasonNotToWrite(null, target, safeguards), reads);
        if (plan.isRefused()) {
            return refusedOutright(plan.refusal());
        }
        reportOffsets(plan.changes());
        OutputFormatter.printSuccess("The patch would " + described(plan.changes()) + ".");
        return finish(0);
    }

    /** Works out every file, then writes them. */
    private int apply(List<PatchedFile> files) {
        PatchPlan plan = PatchPlan.workOut(
                files, target -> ProjectFile.reasonNotToWrite("patch", target, safeguards), reads);
        if (plan.isRefused()) {
            return refusedOutright(plan.refusal());
        }
        reportOffsets(plan.changes());
        return carryOut(plan.changes());
    }

    /**
     * Says where a hunk went in when it did not go in where the patch said.
     *
     * <p>A hunk located by its lines rather than by its number is a guess, and a good one, but the
     * caller wrote a line number and is entitled to know it was not the one used. {@code git apply}
     * reports the same thing the same way.</p>
     */
    private static void reportOffsets(List<PatchPlan.Intended> intended) {
        for (PatchPlan.Intended one : intended) {
            for (String offset : one.offsets()) {
                OutputFormatter.printWarning(one.name() + ": " + offset);
            }
        }
    }

    /** Does every worked-out change, reporting each one. */
    private int carryOut(List<PatchPlan.Intended> intended) {
        List<String> done = new ArrayList<>();
        for (PatchPlan.Intended one : intended) {
            try {
                one.carryOut(reads);
                done.add(one.name());
            } catch (IOException impossible) {
                // Past this point some files are already changed. Saying which, and which is not,
                // is the only honest answer left.
                OutputFormatter.printError("Could not " + one.verb() + " " + one.target() + ": "
                                           + impossible.getMessage());
                OutputFormatter.printWarning("Already done: " + String.join(", ", done));
                return finish(1);
            }
        }
        OutputFormatter.printSuccess("Patched " + String.join(", ", done) + ".");
        return finish(0);
    }

    /** What a dry run would do, in one phrase. */
    private static String described(List<PatchPlan.Intended> intended) {
        List<String> each = new ArrayList<>();
        for (PatchPlan.Intended one : intended) {
            each.add(one.verb() + " " + one.name());
        }
        return String.join(", ", each);
    }

    /** The patch itself, read out of a file. */
    private String fromFile(String given) {
        Path file  = ProjectFile.at(given);
        String why = ProjectFile.reasonNotToTouch("patch", file, safeguards);
        if (why != null) {
            OutputFormatter.printError(why);
            return null;
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            OutputFormatter.printError("Could not read the patch from " + given + ": "
                                       + unreadable.getMessage());
            return null;
        }
    }

    /** Reports a patch that will not be applied at all, rather than one file of it. */
    private int refusedOutright(String why) {
        OutputFormatter.printError(why);
        OutputFormatter.printWarning("Nothing was written. A patch goes in whole or not at all.");
        return finish(1);
    }

    private int refuse(String message) {
        OutputFormatter.printError(message);
        OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
        return finish(1);
    }

    private int finish(int exitCode) {
        completeCommandLogging(exitCode);
        return exitCode;
    }

    /** What one invocation asked for. */
    private static final class Options {

        private String  patchText;
        private String  patchFile;
        private boolean dryRun;

        static Options read(String[] args) {
            Options options = new Options();
            if (args == null) {
                return options;
            }
            int next = 0;
            while (next < args.length) {
                next = options.take(args, next) + 1;
            }
            return options;
        }

        /**
         * Takes one token, and the value after it when it is an option that has one.
         *
         * @return the index of the last token taken
         */
        private int take(String[] args, int at) {
            String token = args[at];
            if (token == null) {
                return at;
            }
            // A patch is recognised by holding more than one line, not by what it starts with. Its
            // first line is "--- a/path", which reads as an option to anything that asks only
            // whether an argument begins with a dash.
            if (token.indexOf('\n') >= 0) {
                patchText = token;
            } else if (DRY_RUN.contains(token)) {
                dryRun = true;
            } else if (VALUED.contains(token) && at + 1 < args.length) {
                patchFile = args[at + 1];
                return at + 1;
            } else if (!token.startsWith("-") && patchText == null) {
                patchText = token;
            }
            return at;
        }
    }

    @Override
    public String getUsage() {
        return "patch <diff> [options]\n"
             + "  The diff is one argument, in unified format, as `diff` and `git diff` print it.\n"
             + "  -f, --file <path>  Read the patch from a file instead\n"
             + "  -n, --dry-run      Say whether it would apply, without writing anything\n"
             + "  Every file is worked out before any is written, so a patch that does not fit\n"
             + "  changes nothing at all.";
    }
}
