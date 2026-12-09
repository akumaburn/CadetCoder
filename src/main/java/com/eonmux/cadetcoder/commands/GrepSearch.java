package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.eonmux.cadetcoder.util.Ticker;

import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * The walk itself: every file in scope, read and matched, with a record of what could not be.
 *
 * <h2>Why nothing here ends the walk</h2>
 *
 * <p>A search answers a question about a project, and a project always has something in it that
 * cannot be read -- a root-owned directory, a mount that hiccuped, a file in some encoding from
 * 1998. Letting one of those unwind the entire walk discards every match found before it, so the
 * person gets an I/O error where they asked a question. Every failure here is recorded
 * against the path it happened to and the walk continues; {@link GrepOmissions} says at the end
 * what was missed, so an omission is never silent either.</p>
 *
 * <p>The same goes for what the walk chose not to look at: a subtree pruned for being hidden or
 * excluded, and a file the security rules refused, are each recorded and reported rather than
 * dropped. The claim above is only worth anything if it holds for the omissions this class decides
 * on as well as the ones the file system forces on it.</p>
 */
final class GrepSearch {

    /** How many directories the walk enters between one interrupt check and the next. */
    private static final int DIRECTORIES_BETWEEN_INTERRUPT_CHECKS = 10;

    /** How many files the walk visits between one interrupt check and the next. */
    private static final int FILES_BETWEEN_INTERRUPT_CHECKS = 50;

    /** A file this slow to search, in milliseconds, is named in the performance log. */
    private static final long SLOW_FILE_MILLIS = 10;

    /** A file with more matching lines than this is named in the performance log. */
    private static final int PRODUCTIVE_FILE_LINES = 100;

    private final GrepScope             scope;
    private final GrepMatching          matching;
    private final BooleanSupplier       interrupted;
    private final LoggingCommandSupport log;
    /** What the time each file took to search is measured on. */
    private final Ticker                ticker;
    private final SecurityValidator     securityValidator;
    private final ProjectTreeWalk       treeWalk;
    private final GrepOmissions         omissions;

    /** Set the moment anything here gives up on the user's behalf; see {@link #wasCutShort()}. */
    private boolean cutShort;

    /**
     * The command a search runs for.
     *
     * @param interrupted whether the person at the terminal has asked for this to stop
     * @param log         where the walk narrates itself
     * @param ticker      what the time each file took to search is measured on
     */
    record Caller(BooleanSupplier interrupted, LoggingCommandSupport log, Ticker ticker) {
    }

    /**
     * @param scope    where to look
     * @param matching what counts as a match, and what is kept around one
     * @param access   the file rules every file is put to, and what the walk skips
     * @param caller   whether to stop, where the walk narrates itself, and what its time is
     *                 measured on
     */
    GrepSearch(GrepScope scope, GrepMatching matching, FileAccess access, Caller caller) {
        this.scope             = scope;
        this.matching          = matching;
        this.interrupted       = caller.interrupted();
        this.log               = caller.log();
        this.ticker            = caller.ticker();
        this.securityValidator = access.rules();
        this.treeWalk          = access.treeWalk();
        this.omissions         = new GrepOmissions(access.rules());
    }

    /** @return what the walk has not read as it stood, so far */
    GrepOmissions omissions() {
        return omissions;
    }

    /**
     * Every file in scope that matches, and where in it.
     *
     * @param regexPattern what to look for
     * @return the matches, by file, in path order
     * @throws IOException if the walk itself cannot start
     */
    Map<Path, List<GrepMatch>> matches(Pattern regexPattern) throws IOException {
        log.logStep("Starting file tree walk", String.format("Start path: %s", scope.start()));
        Map<Path, List<GrepMatch>> results = new TreeMap<>();
        GrepFileReader             reader  = new GrepFileReader(regexPattern, matching, interrupted,
                                                                log);
        Walker walker = new Walker(reader, results);
        Files.walkFileTree(scope.start(), EnumSet.noneOf(FileVisitOption.class), scope.maxDepth(),
                           walker);
        cutShort = cutShort || reader.wasCutShort();

        log.logDataProcessing("file_tree", "directories visited", walker.visitedDirs, 0);
        log.logDataProcessing("file_tree", "directories skipped", walker.skippedDirs, 0);
        log.logDataProcessing("file_tree", "files visited", walker.visitedFiles, 0);
        log.logDataProcessing("file_tree", "files processed", walker.processedFiles, 0);
        log.logDataProcessing("file_tree", "interruption checks", walker.interruptionChecks, 0);
        return results;
    }

    /**
     * Whether the walk was stopped before it had seen everything.
     *
     * <p>The result of a search that ended early is a different thing from the result of one that
     * finished, and this is what carries the difference out of here. Without it a walk terminated
     * part-way returns its partial map, and the caller reports "Found 37 matches in 12 files" -- or,
     * when the stop lands before the first match, "No matches found" -- for a search that has not
     * looked, both as success.</p>
     *
     * @return whether what was returned is all there was
     */
    boolean wasCutShort() {
        return cutShort;
    }

    /** Searches one file, degrading per file rather than per walk. */
    private void searchOne(Path file, GrepFileReader reader, Map<Path, List<GrepMatch>> results) {
        try {
            long                     started = ticker.nanos();
            GrepFileReader.FileLines read    = reader.read(file);
            long                     took    = ticker.since(started).toMillis();

            if (read.decodedLossily()) {
                omissions.decodedLossily(file);
            }
            if (!read.lines().isEmpty()) {
                results.put(file, read.lines());
            }
            logIfNotable(file, read.lines().size(), took);
        } catch (IOException | RuntimeException e) {
            // One file of the walk: whatever stops it being read -- an I/O failure, a decoding
            // failure raised from inside the stream as an UncheckedIOException, or anything else a
            // damaged file provokes -- costs that file alone, and every match found so far is kept.
            log.logWarning("File read error", String.format("Error reading file: %s - %s", file, e));
            omissions.unsearchableFile(file);
        }
    }

    /** Names a file in the log when it was slow or unusually productive; the rest would drown it. */
    private void logIfNotable(Path file, int found, long took) {
        if (took <= SLOW_FILE_MILLIS && found <= PRODUCTIVE_FILE_LINES) {
            return;
        }
        log.logPerformance(String.format("File search: %s", file.getFileName()), took);
        if (found > PRODUCTIVE_FILE_LINES) {
            log.logDataProcessing("file_search", String.format("matches in %s", file.getFileName()),
                                  found, took);
        }
    }

    /**
     * Whether this file is one the caller asked about, and one this tool may read.
     *
     * <p>The security rules are asked last, so a file the caller's own globs had already ruled out
     * is not reported as a refusal it never came close to.</p>
     */
    private boolean inScope(Path file) {
        return wantedByCaller(file) && readable(file);
    }

    /**
     * Whether the caller's globs keep this file.
     *
     * <p>The globs are matched against the path relative to the search root so that a recursive
     * glob like {@code **}{@code /*.java} behaves as expected while a bare {@code *.java} still
     * matches a file directly under the root.</p>
     */
    private boolean wantedByCaller(Path file) {
        if (Files.isDirectory(file)) {
            return false;
        }
        Path fileName = file.getFileName();
        return fileName != null && scope.globsAdmit(matchTarget(file, fileName));
    }

    /**
     * Whether this tool may read the file, recording why not when it may not.
     *
     * <p>Asked of the resolved path, because that is the file whose bytes are about to be read.</p>
     */
    private boolean readable(Path file) {
        String resolved = resolved(file).toString();
        if (securityValidator.isSensitiveCredentialFile(resolved)) {
            omissions.refusedCredentialFile(file);
            return false;
        }
        // The rule `read`, `write` and `ls` go through, and the only one that knows about protected
        // system locations and the project boundary. Unasked here, it would leave a search as the
        // one way into this tool that opens /etc/passwd and prints it line by line.
        if (!securityValidator.isFileAccessAllowed(resolved)) {
            omissions.refusedUnsafePath(file);
            return false;
        }
        // Recorded, not dropped. Returning false in silence would leave a file in scope that cannot
        // be opened simply absent from the results -- and an omission the user cannot see reads
        // exactly like the pattern not being there.
        if (!Files.isReadable(file)) {
            omissions.unsearchableFile(file);
            return false;
        }
        return true;
    }

    /**
     * The file with every symbolic link on the way to it followed.
     *
     * <h2>Why the security rules are asked about this and not about the path the walk holds</h2>
     *
     * <p>A symbolic link is a name in one place and content in another. The walk does not follow
     * links when it descends, so the path it hands out is the link's own, but {@code Files.lines}
     * follows one when it reads. Asked about the name, the denylist saw an ordinary file under the
     * search root and said yes to whatever the link pointed at.</p>
     *
     * @param file the path the walk reached
     * @return the real path, or the absolute path when the real one cannot be taken
     */
    private Path resolved(Path file) {
        try {
            return file.toRealPath();
        } catch (IOException e) {
            // A link with no target, or a path that moved mid-walk. The absolute form is the more
            // cautious of the two answers available, since it is what the caller's globs matched.
            log.logWarning("File access", String.format("Could not resolve %s - %s", file, e));
            return file.toAbsolutePath().normalize();
        }
    }

    /** The file relative to the search root when possible, otherwise the bare file name. */
    private Path matchTarget(Path file, Path fileName) {
        try {
            Path absolute = file.toAbsolutePath();
            if (absolute.startsWith(scope.start())) {
                Path relative = scope.start().relativize(absolute);
                if (relative.getNameCount() > 0 && !relative.toString().isEmpty()) {
                    return relative;
                }
            }
        } catch (IllegalArgumentException e) {
            // Different roots; fall through to the file-name fallback below.
            log.logWarning("Glob matching",
                           "Unable to relativize " + file + " against " + scope.start());
        }
        return fileName;
    }

    /**
     * The visitor that does the walking, and what it saw for the debug log.
     *
     * <p>Counts as fields because a file visitor cannot return them.</p>
     */
    private final class Walker extends SimpleFileVisitor<Path> {

        private final GrepFileReader             reader;
        private final Map<Path, List<GrepMatch>> results;

        private int visitedDirs;
        private int skippedDirs;
        private int visitedFiles;
        private int processedFiles;
        private int interruptionChecks;

        Walker(GrepFileReader reader, Map<Path, List<GrepMatch>> results) {
            this.reader  = reader;
            this.results = results;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            visitedDirs++;
            // Asked every ten directories: often enough that a large tree stops promptly,
            // seldom enough that the check is not itself the cost of the walk.
            if (visitedDirs % DIRECTORIES_BETWEEN_INTERRUPT_CHECKS == 0
                && stopping("Directory traversal", visitedDirs + " directories")) {
                return FileVisitResult.TERMINATE;
            }
            if (scope.prunes(dir, treeWalk)) {
                skippedDirs++;
                omissions.prunedDirectory(dir);
                return FileVisitResult.SKIP_SUBTREE;
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            visitedFiles++;
            if (visitedFiles % FILES_BETWEEN_INTERRUPT_CHECKS == 0
                && stopping("File traversal", visitedFiles + " files")) {
                return FileVisitResult.TERMINATE;
            }
            if (inScope(file)) {
                processedFiles++;
                searchOne(file, reader, results);
            }
            return FileVisitResult.CONTINUE;
        }

        /**
         * Records an entry the walk could not open, and keeps walking.
         *
         * <p>The walk records the failure and continues. {@link SimpleFileVisitor}'s default would
         * rethrow it, so one unreadable subdirectory would end the whole walk and discard every
         * match found before it.</p>
         */
        @Override
        public FileVisitResult visitFileFailed(Path file, IOException exc) {
            log.logWarning("File tree walk", String.format("Could not open %s - %s", file, exc));
            if (Files.isDirectory(file)) {
                omissions.unsearchableDirectory(file);
            } else {
                omissions.unsearchableFile(file);
            }
            return FileVisitResult.CONTINUE;
        }

        /** Records a directory whose listing failed part-way through, and keeps walking. */
        @Override
        public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
            if (exc != null) {
                log.logWarning("File tree walk",
                               String.format("Could not finish reading %s - %s", dir, exc));
                omissions.unsearchableDirectory(dir);
            }
            return FileVisitResult.CONTINUE;
        }

        /** Whether the person at the terminal has asked for this to stop, said once where it happened. */
        private boolean stopping(String stage, String reached) {
            interruptionChecks++;
            if (!interrupted.getAsBoolean()) {
                return false;
            }
            cutShort = true;
            log.logStep(stage, "Interrupted by user after visiting " + reached);
            OutputFormatter.printWarning("Operation interrupted by user");
            return true;
        }
    }
}
