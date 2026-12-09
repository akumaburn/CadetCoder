package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.TextFiles;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnmappableCharacterException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reads the files of one search, one at a time, and keeps the lines the search wants from each.
 *
 * <p>Binary content is skipped, but a file that could not be READ is not skipped quietly: the
 * failure goes up to the walk, which records it for the summary line. Swallowing it here would make
 * the file vanish from the results and from the count of what was missed.</p>
 */
final class GrepFileReader {

    /** How many lines a file is read between one interrupt check and the next. */
    private static final int LINES_BETWEEN_INTERRUPT_CHECKS = 100;

    /**
     * What one file contributed.
     *
     * @param lines          the lines kept from it, in file order
     * @param decodedLossily whether it is not valid UTF-8 and was re-read with replacement
     *                       characters
     */
    record FileLines(List<GrepMatch> lines, boolean decodedLossily) {
    }

    private final Pattern               pattern;
    private final GrepMatching          matching;
    private final BooleanSupplier       interrupted;
    private final LoggingCommandSupport log;

    /** Set when the person asked for the search to stop while a file was being read. */
    private boolean cutShort;

    /**
     * @param pattern     what selects a line
     * @param matching    what counts as a match, and what is kept around one
     * @param interrupted whether the person at the terminal has asked for this to stop
     * @param log         where the reading narrates itself
     */
    GrepFileReader(Pattern pattern, GrepMatching matching, BooleanSupplier interrupted,
                   LoggingCommandSupport log) {
        this.pattern     = pattern;
        this.matching    = matching;
        this.interrupted = interrupted;
        this.log         = log;
    }

    /** @return whether some file was left unread part-way because the person asked to stop */
    boolean wasCutShort() {
        return cutShort;
    }

    /**
     * Every line one file contributes to the result.
     *
     * @param file the file to read
     * @return what it contributed; nothing for a binary file
     * @throws IOException          if the file cannot be opened or read
     * @throws UncheckedIOException if reading fails part-way for a reason other than its encoding
     */
    FileLines read(Path file) throws IOException {
        if (!TextFiles.isTextFile(file)) {
            return new FileLines(List.of(), false);
        }
        // Strict UTF-8 first: unchanged fast path for the overwhelming majority of files.
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            return new FileLines(collect(file, lines), false);
        } catch (UncheckedIOException e) {
            if (!decodingFailed(e.getCause())) {
                // A genuine I/O failure, not an encoding problem: let the walk record it rather
                // than pretending the file was searched.
                throw e;
            }
            // isTextFile() has already sniffed out true binaries, so this is a text file in some
            // non-UTF-8 encoding. Re-read it with the malformed bytes replaced by U+FFFD so its
            // matches are still found instead of being lost.
            log.logWarning("File decoding",
                           String.format("Non-UTF-8 content in %s, re-reading with replacement "
                                         + "characters: %s", file, e.getCause()));
            return new FileLines(lossily(file), true);
        }
    }

    /** Whether a cause is a character-decoding failure rather than a genuine I/O failure. */
    private static boolean decodingFailed(Throwable cause) {
        return cause instanceof MalformedInputException
               || cause instanceof UnmappableCharacterException;
    }

    /**
     * Re-reads a file that is not valid UTF-8, substituting U+FFFD for every undecodable byte so the
     * file can still be searched end to end. Only the affected characters are lost; every line is
     * still offered to the pattern.
     */
    private List<GrepMatch> lossily(Path file) throws IOException {
        CharsetDecoder decoder = TextFiles.lossyUtf8Decoder();
        try (BufferedReader reader =
                     new BufferedReader(new InputStreamReader(Files.newInputStream(file), decoder));
             Stream<String> lines = reader.lines()) {
            return collect(file, lines);
        }
    }

    /**
     * Collects the lines worth keeping from an already-open line stream. Shared by the strict UTF-8
     * read and the replacement-character re-read so both apply identical matching rules.
     */
    private List<GrepMatch> collect(Path file, Stream<String> lines) {
        Pass pass = new Pass(file);
        // takeWhile so that an interruption genuinely short-circuits the stream instead of letting
        // every remaining line be fed through. Once the predicate returns false the stream stops
        // feeding lines; the lines kept so far are still returned.
        lines.takeWhile(line -> pass.readsOn()).forEach(pass::offer);
        return pass.finished();
    }

    /** One pass over the lines of one file. */
    private final class Pass {

        private final Path      file;
        private final GrepLines kept = new GrepLines(matching.keptContext());

        private int     lineNumber;
        private int     processed;
        private boolean stoppedHere;

        Pass(Path file) {
            this.file = file;
        }

        /**
         * Whether to read another line: yes, until the person asks for the search to stop.
         *
         * <p>A stream predicate, so it also counts the line it is asked about. Asked of the person
         * every hundredth line only, so the check is not itself the cost of the read.</p>
         */
        boolean readsOn() {
            processed++;
            if (processed % LINES_BETWEEN_INTERRUPT_CHECKS != 0 || !interrupted.getAsBoolean()) {
                return true;
            }
            // The line this predicate is rejecting was counted on the way in and is not read, so
            // the count is put back before it is quoted.
            processed--;
            stoppedHere = true;
            cutShort    = true;
            log.logStep("File content processing", "Interrupted by user after processing "
                                                   + processed + " lines in " + file.getFileName());
            return false;
        }

        /** Offers one line to the pattern, and keeps it when it or its neighbour is wanted. */
        void offer(String line) {
            lineNumber++;
            Matcher matcher  = pattern.matcher(line);
            boolean hasMatch = matcher.find();
            matcher.reset();

            if (hasMatch == matching.invertMatch()) {
                kept.unmatched(lineNumber, line);
                return;
            }
            GrepMatch match = new GrepMatch(lineNumber, line);
            if (matching.highlights()) {
                while (matcher.find()) {
                    match.addMatchPosition(matcher.start(), matcher.end());
                }
            }
            kept.matched(match);
        }

        /**
         * The lines kept, said to be partial when this file was the one the stop landed in.
         *
         * <p>Said only when THIS file was actually cut short, not whenever the sticky interrupt flag
         * is set: the in-stream check only samples every hundredth line, so a 40-line file read
         * completely and correctly would otherwise be announced as "interrupted after processing 40
         * lines".</p>
         */
        List<GrepMatch> finished() {
            List<GrepMatch> collected = kept.collected();
            if (stoppedHere) {
                long found = collected.stream().filter(GrepMatch::matched).count();
                OutputFormatter.printWarning("File search interrupted by user after processing "
                                             + processed
                                             + (processed == 1 ? " line with " : " lines with ")
                                             + found
                                             + (found == 1 ? " match" : " matches"));
            }
            return collected;
        }
    }
}
