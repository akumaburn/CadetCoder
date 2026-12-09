package com.eonmux.cadetcoder.ai.parsing;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How {@code grep} and {@code glob} argument lines are read back into parameters.
 *
 * <h2>Why every flag is recognised</h2>
 *
 * <p>Both commands take flags in two spellings. A flag left unrecognised falls through to the
 * positional branch and is assigned as the search path: a bare {@code --line-number} becomes
 * {@code --path=--line-number} and fails the whole grep; for glob, {@code -p} becomes
 * {@code --path=-p} and {@code --path=src} becomes {@code --path=--path=src}. Every flag the command accepts is listed here, value
 * flags consume their value in both spellings, and an unrecognised {@code -} token is dropped
 * rather than corrupting a positional.</p>
 *
 * <h2>Why {@code --} ends the flags</h2>
 *
 * <p>Dropping every unrecognised {@code -} token makes a pattern that begins with {@code -} -- a
 * character class complement, a command-line flag being searched for -- impossible to ask for: it
 * is read as a flag, dropped, and the grep runs against whatever comes next, or against nothing at
 * all. A bare {@code --} ends the flags here exactly as it does in a shell, so everything after it
 * is a positional however it is spelled. {@link SearchActionArguments} writes that separator back
 * out for the same pattern, which keeps the reader and the writer agreeing.</p>
 *
 * <h2>Where the path comes from</h2>
 *
 * <p>The first positional is the pattern. The path is the last {@code --path} written, and only
 * when there is none the second positional; any further positional is dropped.</p>
 */
final class SearchParameters {

    /** The token that ends the flags, as every shell spells it. */
    static final String END_OF_FLAGS = "--";

    private static final String PATH = "path";

    /**
     * The flags {@code GrepCommand} accepts, stored under the keys {@link SearchActionArguments}
     * re-emits.
     *
     * <p>The context flags are among them because the catalogue advertises them. Unrecognised,
     * their number was not merely dropped: it fell through to the positional branch and became the
     * PATH, so {@code grep "TODO" -C 3} searched a directory called 3.</p>
     */
    private static final FlagGrammar GREP = FlagGrammar.longJoinsOnly(
            Map.ofEntries(
                    Map.entry("--ignore-case", "ignore-case"), Map.entry("-i", "ignore-case"),
                    Map.entry("-I", "ignore-case"),
                    Map.entry("--case-sensitive", "case-sensitive"),
                    Map.entry("--line-number", "line-number"), Map.entry("-n", "line-number"),
                    Map.entry("--count", "count"), Map.entry("-c", "count"),
                    Map.entry("--files-with-matches", "files-with-matches"),
                    Map.entry("-l", "files-with-matches"),
                    Map.entry("--invert-match", "invert"), Map.entry("-v", "invert"),
                    Map.entry("--word", "word"), Map.entry("-w", "word"),
                    Map.entry("--line", "line"), Map.entry("-x", "line"),
                    Map.entry("--column", "column"),
                    Map.entry("--no-line-number", "no-line-number")),
            Map.ofEntries(
                    Map.entry("--include", "include"),
                    Map.entry("--exclude", "exclude"), Map.entry("-e", "exclude"),
                    Map.entry("--path", PATH), Map.entry("-p", PATH),
                    Map.entry("--max-depth", "max-depth"),
                    Map.entry("--after", "after"), Map.entry("-A", "after"),
                    Map.entry("--before", "before"), Map.entry("-B", "before"),
                    Map.entry("--context", "context"), Map.entry("-C", "context")));

    /** The flags {@code GlobCommand} accepts. */
    private static final FlagGrammar GLOB = FlagGrammar.longJoinsOnly(
            Map.of(
                    "--reverse", "reverse", "-r", "reverse",
                    "--include-dirs", "include-dirs", "-d", "include-dirs",
                    "--full-path", "full-path", "-f", "full-path"),
            Map.of(
                    "--path", PATH, "-p", PATH,
                    "--limit", "limit", "-l", "limit",
                    "--sort", "sort", "-s", "sort",
                    "--max-depth", "max-depth"));

    private SearchParameters() {}

    /**
     * Reads {@code glob}'s pattern, path, limit, sort, depth and boolean flags.
     *
     * @param args the tokenized ARGS payload
     * @return the parameters, iterating in the order they are stored
     */
    static Map<String, Object> glob(String[] args) {
        return parametersOf(GLOB.read(args), List.of());
    }

    /**
     * Reads {@code grep}'s pattern, path, include/exclude filters, context and boolean flags.
     *
     * @param args the tokenized ARGS payload
     * @return the parameters, iterating in the order they are stored
     */
    static Map<String, Object> grep(String[] args) {
        return parametersOf(GREP.read(args), List.of("include", "exclude"));
    }

    /**
     * Records what a line says: its flags in the order they were written, then the pattern and the
     * path, then the filters, which is the order the parameters have always been stored in.
     *
     * @param reading the line's flags and positionals
     * @param filters flag parameters recorded after the pattern and path rather than in order
     * @return the parameters, iterating in that order
     */
    private static Map<String, Object> parametersOf(FlagGrammar.Reading reading, List<String> filters) {
        Map<String, Object> flags       = reading.flags();
        List<String>        positionals = reading.positionals();
        Map<String, Object> parameters  = new LinkedHashMap<>();
        flags.forEach((key, value) -> {
            if (!PATH.equals(key) && !filters.contains(key)) {
                parameters.put(key, value);
            }
        });
        if (!positionals.isEmpty()) {
            parameters.put("pattern", positionals.get(0));
        }
        if (flags.containsKey(PATH)) {
            parameters.put(PATH, flags.get(PATH));
        } else if (positionals.size() > 1) {
            parameters.put(PATH, positionals.get(1));
        }
        for (String filter : filters) {
            if (flags.containsKey(filter)) {
                parameters.put(filter, flags.get(filter));
            }
        }
        return parameters;
    }
}
