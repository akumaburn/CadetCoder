package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.util.CommandLineTokenizer;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The commands whose argument line is a payload, read back without being split into words.
 *
 * <h2>Why these lines are not tokenized</h2>
 *
 * <p>{@code write} and {@code multiedit} carry a verbatim payload -- file content, edit blocks --
 * as their trailing argument, {@code patch} carries a diff, and {@code bash} and {@code job} carry a
 * shell line. Splitting any of them on whitespace destroys the structure that is the whole point of
 * it, so each is read from the raw string instead.</p>
 */
final class PayloadParameters {

    private PayloadParameters() {}

    /**
     * A diff is the payload, not a list of words. Tokenised, its {@code ---}, {@code +++} and
     * removed lines read as options, no token held a newline, and {@code PatchCommand} -- which
     * recognises a patch by its line breaks -- answered "That is no patch." to every patch ever
     * proposed.
     *
     * @param argsStr the raw ARGS payload
     * @return the diff under {@code patch}; empty for a blank payload
     */
    static Map<String, Object> patch(String argsStr) {
        return argsStr.isBlank() ? Map.of() : Map.of("patch", argsStr);
    }

    /**
     * The line exactly as it was written. Tokenising it and joining the pieces back with single
     * spaces is not the same command: {@code grep -r "foo bar" .} came back as
     * {@code grep -r foo bar .}, which searches for one word in two files, and which the shell
     * screens were then shown in place of what the model asked for.
     *
     * @param argsStr the raw ARGS payload
     * @return the line under {@code command}; empty for a blank payload
     */
    static Map<String, Object> bash(String argsStr) {
        return argsStr.isBlank() ? Map.of() : Map.of("command", argsStr.trim());
    }

    /**
     * Whole-line for the same reason as {@link #bash}, and kept under the key the job arm reads:
     * what a job is to run is a command line, and {@code JobCommand} decides which parts of it are
     * this command's own options and which belong to the command.
     *
     * @param argsStr the raw ARGS payload
     * @return the line under {@link ParsedAction#RAW_ARGS_KEY}; empty for a blank payload
     */
    static Map<String, Object> job(String argsStr) {
        return argsStr.isBlank() ? Map.of() : Map.of(ParsedAction.RAW_ARGS_KEY, argsStr.trim());
    }

    /**
     * Parses {@code write} arguments: {@code <file_path> <content> [-f]}.
     *
     * <p>The content is captured VERBATIM as the {@code content} parameter - never as {@code limit},
     * as a branch shared with read would map it. That mis-mapping drops the content entirely (the
     * dispatcher emits no {@code limit} for a write), so every write is rejected with "requires at
     * least two arguments". A payload spanning several lines is taken whole: the first
     * line carries the path (and optionally the start of the content), every following line is
     * content.</p>
     *
     * @param argsStr the raw ARGS payload (may be multi-line)
     * @return the parameters, iterating in the order they were read; without a path when none is
     *         given, so validation reports INVALID_PARAMETERS
     */
    static Map<String, Object> write(String argsStr) {
        String[]            payload    = splitFirstLine(argsStr);
        List<String>        headTokens = Arrays.asList(CommandLineTokenizer.tokenize(payload[0]));
        boolean             forced     = headTokens.stream().anyMatch(PayloadParameters::isForce);
        List<String>        head       = headTokens.stream().filter(token -> !isForce(token)).toList();
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (forced) {
            parameters.put("force", true);
        }
        if (head.isEmpty()) {
            return parameters;
        }
        parameters.put("file_path", head.get(0));
        payloadOf(String.join(" ", head.subList(1, head.size())), payload[1])
            .ifPresent(content -> parameters.put("content", content));
        return parameters;
    }

    private static boolean isForce(String token) {
        return token.equals("-f") || token.equalsIgnoreCase("--force");
    }

    /**
     * Parses {@code multiedit} arguments: {@code <file_path> <edits>}. The edit blocks are kept
     * verbatim (including their line structure) as the {@code edits} parameter, so a multi-line
     * block is never dropped and the {@code edits} key is always present when blocks are given.
     *
     * @param argsStr the raw ARGS payload (may be multi-line)
     * @return the parameters, iterating in the order they were read; empty when no path is given
     */
    static Map<String, Object> multiedit(String argsStr) {
        String[]            payload    = splitFirstLine(argsStr);
        String[]            headTokens = CommandLineTokenizer.tokenize(payload[0]);
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (headTokens.length == 0) {
            return parameters;
        }
        parameters.put("file_path", headTokens[0]);
        payloadOf(String.join(" ", Arrays.copyOfRange(headTokens, 1, headTokens.length)), payload[1])
            .ifPresent(edits -> parameters.put("edits", edits));
        return parameters;
    }

    /**
     * Splits a payload into its first line and the remaining body.
     *
     * @param text the raw payload
     * @return a two-element array: [first line, body or {@code null} when there is no non-blank body]
     */
    private static String[] splitFirstLine(String text) {
        int newline = text.indexOf('\n');
        if (newline < 0) {
            return new String[] {text, null};
        }
        String firstLine = text.substring(0, newline);
        if (firstLine.endsWith("\r")) {
            firstLine = firstLine.substring(0, firstLine.length() - 1);
        }
        String body = text.substring(newline + 1);
        return new String[] {firstLine, body.trim().isEmpty() ? null : body};
    }

    /**
     * The part of a payload that sat on the first line together with the remaining body.
     *
     * @param inline the first line's remainder (possibly empty)
     * @param body   the remaining lines, or {@code null}
     * @return the payload; empty when both parts are
     */
    private static Optional<String> payloadOf(String inline, String body) {
        if (body != null) {
            return Optional.of(inline.isEmpty() ? body : inline + "\n" + body);
        }
        return inline.isEmpty() ? Optional.empty() : Optional.of(inline);
    }
}
