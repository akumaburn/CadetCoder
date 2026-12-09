package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.util.CommandLineTokenizer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * A command line as the model wrote it, read back into the parameters the dispatcher expects.
 *
 * <h2>Why each command is read by its own rule</h2>
 *
 * <p>One rule for all of them would store every token as {@code arg0}, {@code arg1}, and so on.
 * The dispatcher reads NAMED parameters, so a numbered one is a parameter it never looks for: every
 * argument of an {@code ls}, {@code suggest}, {@code todowrite}, {@code commit}, {@code webfetch},
 * {@code websearch}, {@code notebook*} or {@code context} action would be silently discarded on its
 * way to the command. The names produced here are exactly the ones
 * {@link ActionArguments} re-emits, which is what keeps the reader and the writer in lockstep.</p>
 *
 * <p>A command whose line is a payload rather than a list of words is read by
 * {@link PayloadParameters}.</p>
 *
 * <p>Every reader hands back a fresh map whose entries iterate in the order they were read, so a
 * caller that replays them sees the same sequence of puts the line describes.</p>
 */
final class ActionParameters {

    /** A grammar with no flags, for commands that take positionals only. */
    private static final FlagGrammar NO_FLAGS = FlagGrammar.posix(Map.of(), Map.of());

    // Flag token -> parameter name tables. The parameter names match what ActionArguments re-emits.
    private static final FlagGrammar LS = FlagGrammar.posix(
        Map.of("-a", "all", "--all", "all",
               "-l", "long", "--long", "long",
               "-R", "recursive", "--recursive", "recursive",
               "-r", "reverse", "--reverse", "reverse",
               "-d", "dirs_first", "--dirs-first", "dirs_first"),
        Map.of("--max-depth", "max_depth"));

    private static final FlagGrammar TODO = FlagGrammar.posix(
        Map.of(),
        Map.of("-i", "id", "--id", "id",
               "-s", "status", "--status", "status",
               "-p", "priority", "--priority", "priority"));

    private static final FlagGrammar COMMIT = FlagGrammar.posix(
        Map.of("-a", "all", "--all", "all",
               "-n", "no_verify", "--no-verify", "no_verify"),
        Map.of());

    private static final FlagGrammar WEBFETCH = FlagGrammar.posix(
        Map.of(), Map.of("-t", "timeout", "--timeout", "timeout"));

    private static final FlagGrammar WEBSEARCH = FlagGrammar.posix(
        Map.of(), Map.of("-n", "num_results", "--num", "num_results"));

    private static final FlagGrammar NOTEBOOK_READ = FlagGrammar.posix(
        Map.of(), Map.of("--cell", "cell"));

    private static final FlagGrammar NOTEBOOK_EDIT = FlagGrammar.posix(
        Map.of(), Map.of("--type", "type", "--mode", "mode"));

    private static final FlagGrammar CONTEXT = FlagGrammar.posix(
        Map.of("-v", "verbose", "--verbose", "verbose"), Map.of());

    private static final FlagGrammar READ = FlagGrammar.posix(
        Map.of(),
        Map.of("--limit", "limit", "-n", "limit",
               "--offset", "offset", "-o", "offset"));

    private static final FlagGrammar MULTIREAD = FlagGrammar.posix(
        Map.of(),
        Map.of("--limit", "limit", "-l", "limit",
               "--offset", "offset", "-o", "offset",
               "--max-files", "max_files",
               "--max-total-lines", "max_total_lines"));

    /**
     * How each command's line is read. A command missing here has its tokens stored as numbered
     * parameters by {@link #numbered}.
     */
    private static final Map<String, Function<String, Map<String, Object>>> READERS = Map.ofEntries(
        Map.entry("write",        PayloadParameters::write),
        Map.entry("multiedit",    PayloadParameters::multiedit),
        Map.entry("patch",        PayloadParameters::patch),
        Map.entry("read",         line -> readArguments(tokens(line))),
        Map.entry("multiread",    line -> multiReadArguments(tokens(line))),
        Map.entry("edit",         ActionParameters::targetAndRequest),
        Map.entry("analyze",      ActionParameters::targetAndRequest),
        Map.entry("explain",      ActionParameters::targetAndRequest),
        Map.entry("grep",         line -> SearchParameters.grep(tokens(line))),
        Map.entry("search",       line -> withTail(line, NO_FLAGS, "query")),
        Map.entry("glob",         line -> SearchParameters.glob(tokens(line))),
        Map.entry("bash",         PayloadParameters::bash),
        Map.entry("job",          PayloadParameters::job),
        Map.entry("ls",           line -> named(line, LS, "path")),
        Map.entry("suggest",      line -> named(line, NO_FLAGS, "type", "file_path")),
        Map.entry("todowrite",    line -> withTail(line, TODO, "content", "action")),
        Map.entry("commit",       line -> withTail(line, COMMIT, "message")),
        Map.entry("webfetch",     line -> withTail(line, WEBFETCH, "prompt", "url")),
        Map.entry("websearch",    line -> withTail(line, WEBSEARCH, "query")),
        Map.entry("notebookread", line -> named(line, NOTEBOOK_READ, "file_path")),
        Map.entry("notebookedit", line -> withTail(line, NOTEBOOK_EDIT, "source", "file_path", "cell_id")),
        Map.entry("context",      line -> named(line, CONTEXT, "action")));

    private ActionParameters() {}

    /**
     * Reads a positional or shell-style argument line into the parameters its command expects.
     *
     * @param argsStr the raw ARGS payload (may be multi-line)
     * @param command the canonical command the arguments are for
     * @return the parameters, iterating in the order they were read
     */
    static Map<String, Object> fromPositional(String argsStr, String command) {
        return READERS.getOrDefault(command, ActionParameters::numbered).apply(argsStr);
    }

    /**
     * The one tokenizer every line that is not a verbatim payload goes through. A copy kept here
     * knew nothing of backslashes, so a grep pattern written {@code case \"kernel\"} lost its
     * quotes.
     */
    private static String[] tokens(String argsStr) {
        return CommandLineTokenizer.tokenize(argsStr);
    }

    /** A command this class does not know: every token, stored as {@code arg0}, {@code arg1}, .... */
    private static Map<String, Object> numbered(String argsStr) {
        String[]            args       = tokens(argsStr);
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            parameters.put("arg" + i, args[i]);
        }
        return parameters;
    }

    /**
     * The first positional is the target; anything after it is free text (the edit request, the
     * aspect to analyze) and is kept as ONE joined argument. Storing only the second token - under
     * the misleading key "limit" - silently truncated every multi-word request to a single word
     * before it reached the command.
     */
    private static Map<String, Object> targetAndRequest(String argsStr) {
        List<String>        positionals = Arrays.asList(tokens(argsStr));
        Map<String, Object> parameters  = byPosition(positionals, "file_path");
        joinedFrom(positionals, 1).ifPresent(request -> parameters.put("request", request));
        return parameters;
    }

    /**
     * A line's flags, then its positionals assigned to names by position; extra positionals are
     * ignored.
     */
    private static Map<String, Object> named(String argsStr, FlagGrammar grammar, String... names) {
        FlagGrammar.Reading reading    = grammar.read(tokens(argsStr));
        Map<String, Object> parameters = new LinkedHashMap<>(reading.flags());
        parameters.putAll(byPosition(reading.positionals(), names));
        return parameters;
    }

    /**
     * A line's flags, its leading positionals assigned to names by position, and every positional
     * after them joined into {@code tail} -- the free text a command takes as one argument, such as a
     * commit message or a fetch prompt. Search takes nothing but that text: sharing grep's reader
     * split the query on whitespace, first word to the pattern and second to the path, which made
     * it unusable exactly where it is most useful.
     */
    private static Map<String, Object> withTail(String argsStr, FlagGrammar grammar, String tail,
                                                String... names) {
        FlagGrammar.Reading reading    = grammar.read(tokens(argsStr));
        Map<String, Object> parameters = new LinkedHashMap<>(reading.flags());
        parameters.putAll(byPosition(reading.positionals(), names));
        joinedFrom(reading.positionals(), names.length).ifPresent(text -> parameters.put(tail, text));
        return parameters;
    }

    /** The positionals under the names given, by position; extra positionals are ignored. */
    private static Map<String, Object> byPosition(List<String> positionals, String... names) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (int i = 0; i < names.length && i < positionals.size(); i++) {
            parameters.put(names[i], positionals.get(i));
        }
        return parameters;
    }

    /** The positionals from {@code from} onwards joined by spaces, empty when there are none. */
    private static Optional<String> joinedFrom(List<String> positionals, int from) {
        if (positionals.size() <= from) {
            return Optional.empty();
        }
        return Optional.of(String.join(" ", positionals.subList(from, positionals.size())));
    }

    /**
     * Parses {@code read} arguments: {@code <file_path> [--limit <n>] [--offset <n>]}, accepting both
     * the {@code --flag=value} and {@code --flag value} spellings. Unrecognized flags are dropped
     * rather than being mistaken for the file path, and a bare second positional integer is still
     * honoured as the limit (the historical shorthand).
     *
     * @param args the tokenized ARGS payload
     * @return the parameters, iterating in the order they were read
     */
    private static Map<String, Object> readArguments(String[] args) {
        FlagGrammar.Reading reading     = READ.read(args);
        List<String>        positionals = reading.positionals();
        Map<String, Object> parameters  = new LinkedHashMap<>(reading.flags());
        if (!positionals.isEmpty()) {
            parameters.put("file_path", positionals.get(0));
        }
        // Historical shorthand: a bare second positional is the line limit.
        if (positionals.size() > 1 && !parameters.containsKey("limit")) {
            parameters.put("limit", positionals.get(1));
        }
        // Store the range as numbers where possible so the dispatcher emits clean CLI tokens.
        parameters.replaceAll((key, value) -> isRangeText(key, value) ? tryParseInteger((String) value) : value);
        return parameters;
    }

    private static boolean isRangeText(String key, Object value) {
        return ("limit".equals(key) || "offset".equals(key)) && value instanceof String;
    }

    /**
     * Parses {@code multiread}'s arguments: EVERY positional is a file path.
     *
     * <p>Unlike {@code read}, a second positional here is another file, never a line limit -- applying
     * read's "bare second positional is the limit" shorthand would silently drop the second file of
     * every batch.</p>
     *
     * @param args the tokenized ARGS payload
     * @return the parameters, iterating in the order they were read
     */
    private static Map<String, Object> multiReadArguments(String[] args) {
        FlagGrammar.Reading reading     = MULTIREAD.read(args);
        List<String>        positionals = reading.positionals();
        Map<String, Object> parameters  = new LinkedHashMap<>(reading.flags());
        if (!positionals.isEmpty()) {
            parameters.put("paths", new ArrayList<>(positionals));
            // Keep file_path pointing at the first path so anything that inspects a single target
            // (logging, the caller's path validation) still sees a sensible value.
            parameters.put("file_path", positionals.get(0));
        }
        return parameters;
    }

    private static Object tryParseInteger(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return value;
        }
    }
}
