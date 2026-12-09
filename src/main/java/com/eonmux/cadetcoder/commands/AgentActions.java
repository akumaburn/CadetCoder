package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.ai.parsing.ActionBlockParser;
import com.eonmux.cadetcoder.ai.parsing.ParsedResponse;
import com.eonmux.cadetcoder.ai.parsing.ParsingContext;
import com.eonmux.cadetcoder.logging.DebugLogger;

import com.eonmux.cadetcoder.util.CommandLineTokenizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The next step, read out of what the model just said.
 *
 * <h2>What is accepted, in priority order</h2>
 *
 * <ol>
 *   <li>a completion signal: a line starting with {@code TASK COMPLETE:} or {@code TASK FAILED:};</li>
 *   <li>a properly delimited {@code ACTION_START}/{@code ACTION_END} block, read by the shared
 *       parser;</li>
 *   <li>a {@code COMMAND:} line, with {@code ARGS:} either inline on the same line or on a
 *       following line;</li>
 *   <li>a bare leading {@code complete <summary>}.</li>
 * </ol>
 *
 * <h2>Why prose is not a command</h2>
 *
 * <p>A reply with none of those markers reads as nothing at all, so the caller can warn and
 * re-prompt with the format reminder. Taking the first word of arbitrary prose as a command means a
 * reply like "Sure, I will help" runs {@code sure}.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
final class AgentActions {

    private AgentActions() {}

    /**
     * The action the model's reply proposes.
     *
     * @param response the model's reply
     * @param blocks   the shared parser a delimited block is read by
     * @return the action, or {@code null} when the reply proposes none
     */
    static AgentAction from(String response, ActionBlockParser blocks) {
        if (response == null) {
            return null;
        }
        String[]    lines = response.split("\n");
        AgentAction found = completionSignal(lines, response);
        if (found == null) {
            // A delimited block goes to the shared parser, the only one that reads ARGS_BEGIN/ARGS_END
            // and the per-command argument mapping: the line scan below reads a single ARGS: line, so
            // a write payload or a multiedit's EDIT blocks would arrive empty.
            found = fromDelimitedBlock(response, blocks);
        }
        if (found == null) {
            found = fromCommandLine(lines, response);
        }
        return found != null ? found : bareCompletion(response);
    }

    /** A reply that opens with the word {@code complete}, the rest of it being the summary. */
    private static AgentAction bareCompletion(String response) {
        String[] words = response.trim().split("\\s+", 2);
        if (!words[0].equalsIgnoreCase("complete")) {
            return null;
        }
        return new AgentAction("complete",
                               words.length > 1 ? words[1].split("\\s+") : new String[0],
                               response);
    }

    /** A {@code TASK COMPLETE:} or {@code TASK FAILED:} line anywhere in the reply. */
    private static AgentAction completionSignal(String[] lines, String response) {
        for (String line : lines) {
            String trimmed = line.trim();
            String upper   = trimmed.toUpperCase();
            if (upper.startsWith("TASK COMPLETE:") || upper.startsWith("TASK FAILED:")) {
                return new AgentAction(
                        "complete",
                        CommandLineTokenizer.tokenize(trimmed.substring(trimmed.indexOf(':') + 1)),
                        response);
            }
        }
        return null;
    }

    /**
     * A {@code COMMAND:} line, with its arguments inline or on a following {@code ARGS:} line.
     *
     * @param lines    the reply, split into lines
     * @param response the reply as a whole, kept on the action
     * @return the action, or {@code null} when no such line is there
     */
    private static AgentAction fromCommandLine(String[] lines, String response) {
        for (int i = 0; i < lines.length; i++) {
            AgentAction action = commandOn(lines, i, response);
            if (action != null) {
                return action;
            }
        }
        return null;
    }

    /**
     * The action named on line {@code at}, when it is a {@code COMMAND:} line that names one.
     *
     * <p>Any extra tokens on the {@code COMMAND:} line are arguments, ahead of those given after
     * {@code ARGS:}.</p>
     */
    private static AgentAction commandOn(String[] lines, int at, String response) {
        int marker = lines[at].toUpperCase().indexOf("COMMAND:");
        if (marker < 0) {
            return null;
        }
        String   rest      = lines[at].substring(marker + "COMMAND:".length()).trim();
        String[] inline    = rest.split("\\s+ARGS:\\s*|\\s+args:\\s*", 2);
        // A command of only characters the tokenizer counts as spaces, which trim() keeps, names none.
        String[] cmdTokens = CommandLineTokenizer.tokenize(inline[0].trim());
        if (cmdTokens.length == 0) {
            return null;
        }
        List<String> args = new ArrayList<>(Arrays.asList(cmdTokens).subList(1, cmdTokens.length));
        if (inline.length > 1 && !inline[1].trim().isEmpty()) {
            Collections.addAll(args, CommandLineTokenizer.tokenize(inline[1].trim()));
        } else {
            appendFollowingArgs(lines, at, args);
        }
        return new AgentAction(cmdTokens[0], args.toArray(new String[0]), response);
    }

    /** The {@code ARGS:} line that follows a {@code COMMAND:} line, if the block has one. */
    private static void appendFollowingArgs(String[] lines, int commandLine, List<String> args) {
        for (int j = commandLine + 1; j < lines.length; j++) {
            String upper = lines[j].trim().toUpperCase();
            if (upper.startsWith("ARGS:")) {
                String value = lines[j].trim().substring("ARGS:".length()).trim();
                if (!value.isEmpty()) {
                    Collections.addAll(args, CommandLineTokenizer.tokenize(value));
                }
                return;
            }
            if (upper.startsWith("ACTION_END") || upper.startsWith("COMMAND:")) {
                return;
            }
        }
    }

    /**
     * Reads an {@code ACTION_START}/{@code ACTION_END} block with the shared block parser.
     *
     * <p>Returns {@code null} when the reply carries no block markers, so the more forgiving line
     * scan still handles the shape models most often produce when they drop them. Delegating rather
     * than teaching the local scanner about {@code ARGS_BEGIN} is deliberate: the shared parser also
     * carries the per-command argument mapping (write's verbatim payload, multiedit's edit blocks,
     * todowrite's flags), all of which the local scanner lacks entirely.</p>
     *
     * <p>The block parser is one of the readings tried in turn over untrusted model text: when it
     * fails on a reply, the failure is logged and the line scan reads the reply instead.</p>
     *
     * @param response the model's reply
     * @param blocks   the shared block parser
     * @return the first action in the block, or {@code null} if there is none to take
     */
    private static AgentAction fromDelimitedBlock(String response, ActionBlockParser blocks) {
        if (!response.toUpperCase().contains("ACTION_START")) {
            return null;
        }
        try {
            return firstBlockAction(response, blocks);
        } catch (RuntimeException e) {
            DebugLogger.getInstance().warn("AgentActions",
                    "The action block could not be read; the reply is scanned line by line", e);
            return null;
        }
    }

    /** The first action the shared block parser reads in the reply, or {@code null}. */
    private static AgentAction firstBlockAction(String response, ActionBlockParser blocks) {
        ParsedResponse parsed = blocks.parse(response, new ParsingContext.Builder(response).build());
        if (parsed == null || parsed.getActions() == null || parsed.getActions().isEmpty()) {
            return null;
        }
        AIAction legacy = parsed.getActions().get(0).toLegacyAction();
        if (legacy == null || legacy.command() == null || legacy.command().isBlank()) {
            return null;
        }
        return new AgentAction(legacy.command(), legacy.arguments(), response);
    }
}
