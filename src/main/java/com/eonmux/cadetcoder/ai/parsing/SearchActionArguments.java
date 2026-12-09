package com.eonmux.cadetcoder.ai.parsing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.asString;
import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.firstString;
import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.flagTrue;

/**
 * How the commands that look things up want to be asked: the two searchers, the globber, and the
 * two that go out to the web.
 *
 * <h2>Why every advertised flag is emitted</h2>
 *
 * <p>Each arm here emits every option its command advertises in the catalog the model is shown. A
 * flag the catalog offers and this class does not translate is a flag the model can ask for and
 * never get -- and the failure is silent, because the parameter is simply dropped on its way to the
 * argument list. Keeping the two in lockstep is what makes the advertised interface true.</p>
 */
final class SearchActionArguments {

    /** The grep switches that follow the path, in the order they are written. */
    private static final List<Switch> GREP_SWITCHES = List.of(
            Switch.of("--ignore-case", "ignore_case", "ignore-case", "case_insensitive", "caseInsensitive"),
            Switch.of("--line-number", "line_number", "line-number", "line_numbers", "lineNumber"),
            Switch.of("--count", "count"),
            Switch.of("--files-with-matches", "files_with_matches", "files-with-matches"),
            Switch.of("--invert-match", "invert", "invert_match", "invert-match"),
            Switch.of("--word", "word", "whole_word", "whole-word"),
            Switch.of("--line", "line", "whole_line", "whole-line"),
            Switch.of("--case-sensitive", "case_sensitive", "case-sensitive"));

    /** The grep switches written after the context options. */
    private static final List<Switch> GREP_OUTPUT_SWITCHES = List.of(
            Switch.of("--column", "column"),
            Switch.of("--no-line-number", "no-line-number", "no_line_number"));

    /** The glob switches, written after its options. */
    private static final List<Switch> GLOB_SWITCHES = List.of(
            Switch.of("--reverse", "reverse"),
            Switch.of("--include-dirs", "include-dirs", "include_dirs", "includeDirs"),
            Switch.of("--full-path", "full-path", "full_path", "fullPath"));

    private SearchActionArguments() {}

    /**
     * One flag that takes no value, and the parameter spellings that ask for it.
     *
     * @param option the flag as the command takes it
     * @param keys   the parameter spellings a model may use for it
     */
    private record Switch(String option, List<String> keys) {

        static Switch of(String option, String... keys) {
            return new Switch(option, List.of(keys));
        }

        void addTo(List<String> args, Map<String, Object> parameters) {
            if (flagTrue(parameters, keys.toArray(String[]::new))) {
                args.add(option);
            }
        }
    }

    private static void addSwitches(List<String> args, Map<String, Object> parameters, List<Switch> switches) {
        for (Switch flag : switches) {
            flag.addTo(args, parameters);
        }
    }

    /**
     * {@code search <query>} and nothing else -- no path, no flags.
     *
     * <p>{@code SearchCommand} joins whatever it is given into the query string, so anything emitted
     * alongside the query is searched for literally. The front ends disagree on the key -- the
     * ACTION-block parser writes {@code query}, the XML and JSON parsers write {@code pattern} -- so
     * both are read here and converge on one argument.</p>
     */
    static ActionArgv search(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String query = firstString(parameters, "query", "pattern");
        if (query != null) {
            args.add(query);
        }
        return new ActionArgv("search", args);
    }

    /**
     * {@code grep <pattern>} then flags.
     *
     * <p>Values are coerced rather than cast, because a model may supply an array where the command
     * wants one string.</p>
     */
    static ActionArgv grep(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String pattern = asString(parameters.get("pattern"));
        addOption(args, "--include", asString(parameters.get("include")));
        addOption(args, "--exclude", asString(parameters.get("exclude")));
        addOption(args, "--path", asString(parameters.get("path")));
        addSwitches(args, parameters, GREP_SWITCHES);
        addOption(args, "--max-depth", firstString(parameters, "max-depth", "max_depth"));
        // The lines around a match. Advertised in the catalogue and implemented by the command, so
        // an action that asks for them has to arrive carrying them.
        addOption(args, "--after-context", asString(parameters.get("after")));
        addOption(args, "--before-context", asString(parameters.get("before")));
        addOption(args, "--context", asString(parameters.get("context")));
        addSwitches(args, parameters, GREP_OUTPUT_SWITCHES);
        putPatternIn(args, pattern);
        return new ActionArgv("grep", args);
    }

    /**
     * {@code glob <pattern>} then everything else AS FLAGS.
     *
     * <p>{@code GlobCommand} accepts the base path only via {@code -p}/{@code --path}; a bare second
     * positional is rejected by its picocli parser.</p>
     */
    static ActionArgv glob(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String pattern = asString(parameters.get("pattern"));
        addOption(args, "--path", asString(parameters.get("path")));
        addOption(args, "--limit", asString(parameters.get("limit")));
        addOption(args, "--sort", asString(parameters.get("sort")));
        addOption(args, "--max-depth", asString(parameters.get("max-depth")));
        addSwitches(args, parameters, GLOB_SWITCHES);
        putPatternIn(args, pattern);
        return new ActionArgv("glob", args);
    }

    /**
     * Puts the pattern into an argument list that already holds the options.
     *
     * <h2>Why a pattern that begins with a dash goes last</h2>
     *
     * <p>The pattern is the first argument, where the command's parser reads a leading {@code -} as
     * an option it does not have and fails the whole search. That makes an ordinary regex --
     * {@code -\d+}, or the name of a flag being looked for in a codebase -- impossible to ask for.
     * Such a pattern is written after a bare {@code --} instead, which every parser involved reads
     * as "no more options", and the pattern arrives as the text it is. A pattern that does not begin
     * with a dash keeps its place at the front, so the argument list is unchanged in the ordinary
     * case.</p>
     *
     * @param args    the options already written, in order
     * @param pattern the pattern, or {@code null} when the action carried none
     */
    private static void putPatternIn(List<String> args, String pattern) {
        if (pattern == null) {
            return;
        }
        if (pattern.startsWith("-")) {
            args.add(SearchParameters.END_OF_FLAGS);
            args.add(pattern);
        } else {
            args.add(0, pattern);
        }
    }

    /** {@code webfetch <url> [prompt] [-t <seconds>]}. The URL must be first. */
    static ActionArgv webfetch(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String url = firstString(parameters, "url", "uri");
        if (url != null) {
            args.add(url);
        }
        String prompt = firstString(parameters, "prompt", "question");
        if (prompt != null) {
            args.add(prompt);
        }
        Integer timeout = action.getIntegerParameter("timeout");
        ActionArguments.addIntegerOption(args, "-t", timeout);
        return new ActionArgv("webfetch", args);
    }

    /** {@code websearch <query> [-n <count>]}. */
    static ActionArgv websearch(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String query = firstString(parameters, "query", "q");
        if (query != null) {
            args.add(query);
        }
        Integer results = action.getIntegerParameter("num_results");
        if (results == null) {
            results = action.getIntegerParameter("num");
        }
        ActionArguments.addIntegerOption(args, "-n", results);
        return new ActionArgv("websearch", args);
    }

    /**
     * Appends {@code --flag=value} as one token when {@code value} is present.
     *
     * <p>The joined form, because these two commands take their options that way; the commands that
     * want two tokens are served by {@link ActionArguments#addIntegerOption}. Which form a command
     * accepts is a fact about that command, so it is stated once per command rather than guessed
     * per option.</p>
     */
    private static void addOption(List<String> args, String flag, String value) {
        if (value != null) {
            args.add(flag + "=" + value);
        }
    }
}
