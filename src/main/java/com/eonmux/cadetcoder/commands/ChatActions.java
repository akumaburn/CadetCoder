package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.ai.parsing.ParsedAction;
import com.eonmux.cadetcoder.ai.parsing.ParsedResponse;
import com.eonmux.cadetcoder.ai.parsing.ResponseParsingEngine;
import com.eonmux.cadetcoder.ai.parsing.toolcalls.ToolCalls;
import com.eonmux.cadetcoder.ui.CommandOutputVisibility;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reading a model's reply as actions, and saying what they are.
 *
 * <h2>What a reply can turn out to be</h2>
 *
 * <p>Three things, and telling them apart is the whole job: an action to run, a final answer, or an
 * attempt at an action that came out malformed. The third is the one that costs something to get
 * wrong -- read as an answer, the run reports success having done nothing at all -- so it is
 * detected positively rather than assumed from the absence of a parse.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
final class ChatActions {

    /** The completion marker the chat prompt instructs the model to use for its final answer. */
    private static final String SUCCESS_MARKER = "SUCCESS:";

    /**
     * How sure the engine has to be about an inferred action before it counts as one.
     *
     * <p>Only consulted for a result the engine did not already mark as fallback-only; see
     * {@link #isFallbackOnly}.</p>
     */
    private static final double CONFIDENCE_THRESHOLD = 0.7;

    /**
     * An {@code action:} label at the start of a line.
     *
     * <p>Anchored, so ordinary prose that happens to mention the word "action" is not read as a
     * botched block and does not trigger a needless retry of a perfectly good final answer.</p>
     */
    private static final Pattern ACTION_LABEL_LINE =
            Pattern.compile("(?m)^\\s*action\\s*:", Pattern.CASE_INSENSITIVE);

    /**
     * A line that is the bare keyword {@code ACTION}, with no colon and no framing.
     *
     * <p>"ACTION\ncat README.md" is an attempted action block, not an answer: the parser extracts no
     * command from it, and without this signal the turn is misclassified as a terminal explanation
     * and the loop reports success having done nothing.</p>
     */
    private static final Pattern BARE_ACTION_LINE = Pattern.compile("(?im)^\\s*action\\s*$");

    /** A reasoning block some models write inline, which is not part of the reply. */
    private static final Pattern THINKING = Pattern.compile("<think>.*?</think>", Pattern.DOTALL);

    /** The two replies a format correction accepts, as {@link #formatHint} states them. */
    private static final String THE_FORMAT =
            "\n\nReply with exactly ONE action block, in this format and no other:\n\n"
            + "ACTION_START\n"
            + "COMMAND: read\n"
            + "ARGS: src/main/java/Example.java\n"
            + "REASON: Read the example file to understand the structure\n"
            + "ACTION_END\n\n"
            + "COMMAND must be one of the available commands, ARGS the arguments it takes, "
            + "and REASON why this step helps.\n\n"
            + "If instead you already have everything you need, reply with a single line "
            + "beginning:\n\n"
            + "SUCCESS: <your complete answer>\n\n"
            + "Generate your response now:";

    private ChatActions() {
    }

    /**
     * Whether the reply carries the prompt's own completion marker.
     *
     * <p>The marker is looked for after any inline reasoning. A model that reasons in its reply
     * and then answers has answered.</p>
     *
     * @param reply the raw model reply
     * @return {@code true} when the model is presenting its final answer rather than a tool call
     */
    static boolean carriesSuccessMarker(String reply) {
        return reply != null && withoutThinking(reply).startsWith(SUCCESS_MARKER);
    }

    /**
     * @param reply the raw model reply
     * @return the reply without its inline reasoning blocks, trimmed
     */
    static String withoutThinking(String reply) {
        return THINKING.matcher(reply).replaceAll("").trim();
    }

    /**
     * The prose a reply carries beside its action, which is where a run states its plan.
     *
     * <p>The directive tells a run driven to the end to write its plan out before the first
     * action, in the same reply as that action's block. Everything before the block is therefore
     * the plan as the run filed it -- and capturing it there, once, is what lets a closing
     * question quote it back instead of trusting the run to recall it at the moment it most wants
     * to have written something else.</p>
     *
     * @param reply the raw model reply
     * @return the prose before the action block, trimmed; empty when the reply is all action
     */
    static String planProse(String reply) {
        if (reply == null) {
            return "";
        }
        String text = withoutThinking(reply);
        int block = text.indexOf("ACTION_START");
        if (block >= 0) {
            text = text.substring(0, block);
        }
        return text.strip();
    }

    /**
     * Whether the engine could not find a structured action and inferred one from prose.
     *
     * <p>Such a parse must never be executed: the fuzzy/semantic layer accepts any text and invents
     * a command from it -- a plain answer became a bogus {@code read}; an ACTION block missing only
     * its {@code REASON:} line became a {@code bash} execution of the surrounding prose. The engine
     * marks these results explicitly; the confidence check below is a second signal for any fallback
     * result that reaches here unmarked.</p>
     *
     * @param parsed the engine's result for this turn
     * @return {@code true} when no structured ACTION/JSON/XML action was found
     */
    static boolean isFallbackOnly(ParsedResponse parsed) {
        if (parsed == null) {
            return false;
        }
        if (ResponseParsingEngine.isFallbackOnly(parsed)) {
            return true;
        }
        ParsedResponse.ParsingStrategy strategy = parsed.getStrategyUsed();
        boolean inferred = strategy == ParsedResponse.ParsingStrategy.FUZZY_PARSING
                           || strategy == ParsedResponse.ParsingStrategy.SEMANTIC_PARSING;
        return inferred && parsed.getConfidence() < CONFIDENCE_THRESHOLD;
    }

    /**
     * Whether a reply that parsed as no action was nonetheless trying to be one.
     *
     * <p>Only structural markers count: a label at the start of a line, the bare keyword on its own
     * line, the XML tags, the {@code ACTION_START}/{@code ACTION_END} fragments, or the opening of
     * one of the tool-call notations a model writes when it reaches past the format it was asked
     * for.</p>
     *
     * <h2>Why a broken tool call counts</h2>
     *
     * <p>A reply carrying a notation that this could not read is an attempt at an action, exactly as
     * a broken ACTION block is. Without the notations listed here such a reply fell through to the
     * branch that treats a reply as the model's final answer, so the run ended reporting success
     * over a call it had never made -- the worst of the three outcomes, because nothing on screen
     * says the work did not happen.</p>
     *
     * <p>A reply that opens with {@code SUCCESS:} does not reach this check. The turn reads the
     * marker first, and an answer that quotes one of these notations is an answer.</p>
     *
     * @param reply the raw model reply
     * @return {@code true} when the turn should be sent back for format correction
     */
    static boolean looksLikeABotchedAction(String reply) {
        if (reply == null) {
            return false;
        }
        if (ACTION_LABEL_LINE.matcher(reply).find() || BARE_ACTION_LINE.matcher(reply).find()) {
            return true;
        }
        if (ToolCalls.appearIn(reply)) {
            return true;
        }
        String lower = reply.toLowerCase();
        return lower.contains("<action>")
               || lower.contains("</action>")
               || lower.contains("action_start")
               || lower.contains("action_end");
    }

    /**
     * The actions a parsed reply actually asks for.
     *
     * <p>A low-confidence fuzzy or semantic fallback means the model answered in prose rather than
     * asking for a tool, so nothing is run for it: executing the parser's guess is how a run ends up
     * reading a file nobody named.</p>
     *
     * @param parsed the engine's result
     * @param log    where to record what was converted, skipped, and doubted
     * @return the runnable actions, in order; empty for a fallback-only parse
     */
    static List<AIAction> requestedBy(ParsedResponse parsed, LoggingCommandSupport log) {
        return isFallbackOnly(parsed) ? new ArrayList<>() : runnable(parsed, log);
    }

    /**
     * The actions of a parse, in the form the dispatcher takes them.
     *
     * @param parsed the engine's result
     * @param log    where to record what was converted, skipped, and doubted
     * @return the runnable actions, in order
     */
    static List<AIAction> runnable(ParsedResponse parsed, LoggingCommandSupport log) {
        List<AIAction> runnable = new ArrayList<>();
        for (ParsedAction action : parsed.getActions()) {
            log.logDebug("Action Conversion",
                    String.format("Converting action: %s (confidence: %.2f, validation: %s)",
                                  action.getCommand(), action.getConfidence(), action.getValidation()));
            if (isUnexecutable(action)) {
                log.logWarning("Action Validation", String.format(
                        "Skipping unexecutable action '%s' (%s) - diverting to format correction",
                        action.getCommand(), action.getValidation()));
                continue;
            }
            runnable.add(action.toLegacyAction());
            logDoubts(action, log);
        }
        return runnable;
    }

    /** Records what makes a runnable action doubtful: a validation issue, or low confidence. */
    private static void logDoubts(ParsedAction action, LoggingCommandSupport log) {
        if (action.getValidation() != ParsedAction.ValidationResult.VALID) {
            log.logWarning("Action Validation",
                    String.format("Action '%s' has validation issues: %s",
                                  action.getCommand(), action.getValidationMessage()));
        }
        if (action.isLowConfidence()) {
            log.logWarning("Action Confidence",
                    String.format("Action '%s' has low confidence: %.2f",
                                  action.getCommand(), action.getConfidence()));
        }
    }

    /**
     * Whether an action the parser produced must not be run whatever else it says.
     *
     * <h2>Why the verdict is read here and not only upstream</h2>
     *
     * <p>{@code ResponseParsingEngine} drops a dangerous action before a caller ever sees it, so in
     * a normal turn nothing reaches this method that it needs to refuse. That is exactly why the
     * check belongs here as well: this conversion is the last thing between a parse and a dispatch,
     * and reading a verdict of {@code SECURITY_RISK} and running the action anyway is a decision no
     * code should make on the strength of a filter somewhere else still being in the path.</p>
     *
     * <p>{@code INVALID_PARAMETERS} is deliberately not on the list. That verdict means the parser
     * could not find an argument it expected, and a command asked for without its argument answers
     * with its own usage -- which tells the model what to fix. Dropping it silently would not.</p>
     *
     * <p>An unknown or empty command is refused for a different reason: dispatching one turns a
     * garbled reply into a spurious "Executing: &lt;junk&gt;" and a failure the model then tries to
     * recover from. Leaving no actions routes the turn to the format-correction re-prompt instead.</p>
     */
    private static boolean isUnexecutable(ParsedAction action) {
        return action.getValidation() == ParsedAction.ValidationResult.INVALID_COMMAND
               || action.getValidation() == ParsedAction.ValidationResult.SECURITY_RISK
               || action.getCommand() == null
               || action.getCommand().trim().isEmpty();
    }

    /**
     * What to tell a model whose reply could not be parsed.
     *
     * <h2>Why this restates the system prompt</h2>
     *
     * <p>The correction asks for the format the model was instructed to use, and only that one. The
     * system prompt lists a JSON object among the formats that must not be used, so a correction
     * that offered it -- the one moment the model is being corrected -- would tell it to switch to
     * the format its instructions forbid.</p>
     *
     * <p>The failure is a reply that carried neither an action nor a completion, so both accepted
     * replies are named: one ACTION block, or a SUCCESS line.</p>
     *
     * @param parsed the engine's result, which names what it tried and what went wrong
     * @return the correction to send back
     */
    static String formatHint(ParsedResponse parsed) {
        StringBuilder hint = new StringBuilder();
        hint.append("Your response could not be parsed. ");
        if (parsed.getStrategyUsed() != null) {
            hint.append(String.format("Last attempted strategy: %s. ", parsed.getStrategyUsed()));
        }
        if (!parsed.getErrors().isEmpty()) {
            hint.append("Errors encountered: ");
            hint.append(String.join(", ", parsed.getErrors()));
            hint.append(". ");
        }
        return hint.append(THE_FORMAT).toString();
    }

    /**
     * Announces the action about to run, and why.
     *
     * <p>Emitted as a <em>sub-header</em>: the interactive shell turns a sub-header inside a
     * command's result into a nested, Tab-navigable section, so each action the model takes becomes
     * one browsable step of the run.</p>
     *
     * <p>The model's stated reason follows on its own line. It is printed here, before the command
     * runs and its output is captured, because printed inside the capture it would reach neither the
     * console nor the model. It is the one piece of an action that explains the run, so it is worth
     * a line.</p>
     *
     * @param action the action about to be executed
     */
    static void announce(AIAction action) {
        if (action == null) {
            return;
        }
        StringBuilder step = new StringBuilder(CommandOutputVisibility.describe(
                action.command(),
                action.argumentLine()));

        // The reason goes on a continuation line of the announcement rather than on an information
        // line of its own. It is not the tool telling the user something; it is part of what this
        // step is, and read as a separate marked line it was indistinguishable from the run's
        // telemetry and from the step's outcome, which wore the same marker.
        if (action.explanation() != null && !action.explanation().isBlank()) {
            step.append('\n').append(action.explanation().strip());
        }
        OutputFormatter.printSubheader(step.toString());
    }

    /**
     * An action as a concise {@code command arg1 arg2} descriptor, for display and failure messages.
     *
     * <p>Deliberately the command and its arguments rather than {@code explanation}, the model's
     * free-text reasoning: that can be a large blob -- and, before response sanitization, even
     * leaked chat-template tokens -- which must never be surfaced as the thing being executed.</p>
     *
     * @param action the action to describe
     * @return the descriptor
     */
    static String describe(AIAction action) {
        if (action == null) {
            return "(no action)";
        }
        String command = action.command() != null ? action.command().trim() : "";
        String joined  = action.argumentLine().trim();
        if (!command.isEmpty() && !joined.isEmpty()) {
            return command + " " + joined;
        }
        return command.isEmpty() ? "(empty action)" : command;
    }

    /**
     * @param candidates the strings to consider, in order of preference
     * @return the first that has content, trimmed, or {@code null} when none do
     */
    static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.trim();
            }
        }
        return null;
    }
}
