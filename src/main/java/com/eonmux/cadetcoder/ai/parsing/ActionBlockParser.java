package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.util.Ticker;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parsing strategy that handles the ACTION_START/ACTION_END format, which the chat prompt asks for.
 * It runs before every other strategy.
 *
 * Expected format:
 * ACTION_START
 * COMMAND: command_name
 * ARGS: arg1, arg2, arg3
 * REASON: Brief explanation
 * ACTION_END
 *
 * <p>An argument payload may also span several lines - either as the continuation lines that follow
 * {@code ARGS:} (everything up to the next structural label belongs to the payload), or inside an
 * explicit {@code ARGS_BEGIN}/{@code ARGS_END} block when the payload itself contains lines that look
 * like labels. Multi-line payloads are what make {@code write} content and {@code multiedit} edit
 * blocks expressible at all; the single-line form is unchanged and still parses exactly as before.</p>
 */
public final class ActionBlockParser implements ParsingStrategy {

    /**
     * Line-leading labels that end a multi-line {@code ARGS:} payload. A payload runs until the next
     * one of these (or the end of the block), which is what allows an argument value to span lines
     * without swallowing the rest of the response - critically, without swallowing a following
     * {@code ACTION_END}/{@code ACTION_START} pair and merging two blocks into one.
     */
    private static final String ARGS_TERMINATOR =
        "(?:REASON|REASONING|WHY|COMMAND|CMD|ARGS|ARGUMENTS|PARAMS)\\s*:|ACTION_(?:START|END)|ARGS_(?:BEGIN|END)";

    /** Payload of an {@code ARGS:} field: any text up to the next structural label line. */
    private static final String INLINE_ARGS_PAYLOAD =
        "((?:(?!\\r?\\n[ \\t]*(?:" + ARGS_TERMINATOR + ")).)*)";

    /** Payload of an {@code ARGS_BEGIN}/{@code ARGS_END} block: any text up to the closing marker. */
    private static final String DELIMITED_ARGS_PAYLOAD =
        "((?:(?!\\r?\\n[ \\t]*ARGS_END).)*)";

    // Strict block. Group 1 = command, group 2 = ARGS_BEGIN payload (if used), group 3 = ARGS: payload
    // (if used), group 4 = reason.
    private static final Pattern ACTION_BLOCK_PATTERN = Pattern.compile(
        "ACTION_START\\s*\\n" +
        "COMMAND:\\s*([^\\n]+)\\s*\\n" +
        "(?:ARGS_BEGIN[ \\t]*\\r?\\n" + DELIMITED_ARGS_PAYLOAD + "\\r?\\n[ \\t]*ARGS_END" +
        "|ARGS:[ \\t]*" + INLINE_ARGS_PAYLOAD + ")\\s*\\n" +
        "REASON:\\s*([^\\n]+)\\s*\\n" +
        "ACTION_END",
        Pattern.CASE_INSENSITIVE | Pattern.MULTILINE | Pattern.DOTALL
    );

    // More flexible pattern for malformed blocks
    private static final Pattern FLEXIBLE_ACTION_PATTERN = Pattern.compile(
        "ACTION_START\\s*(.+?)\\s*ACTION_END",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    // Individual field patterns for flexible parsing
    private static final Pattern COMMAND_PATTERN = Pattern.compile(
        "(?:COMMAND|CMD):\\s*([^\\n]+)",
        Pattern.CASE_INSENSITIVE
    );

    private static final Pattern ARGS_PATTERN = Pattern.compile(
        "(?:ARGS|ARGUMENTS|PARAMS):[ \\t]*" + INLINE_ARGS_PAYLOAD,
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    private static final Pattern DELIMITED_ARGS_PATTERN = Pattern.compile(
        "ARGS_BEGIN[ \\t]*\\r?\\n" + DELIMITED_ARGS_PAYLOAD + "\\r?\\n[ \\t]*ARGS_END",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    /** A structural label at the start of what follows a payload. */
    private static final Pattern LEADING_LABEL = Pattern.compile(
        "^\\s*(?:" + ARGS_TERMINATOR + ")",
        Pattern.CASE_INSENSITIVE
    );

    private static final Pattern REASON_PATTERN = Pattern.compile(
        "(?:REASON|REASONING|WHY):\\s*([^\\n]+)",
        Pattern.CASE_INSENSITIVE
    );

    /** Confidence for a block that matched the strict, fully-labelled format. */
    private static final double STRICT_BASE_CONFIDENCE = 0.9;

    /** Confidence for a block recovered by the flexible field-by-field parser. */
    private static final double FLEXIBLE_BASE_CONFIDENCE = 0.8;

    /**
     * Multiplier applied when a block carries no {@code REASON:}. A missing rationale is a cosmetic
     * defect, not a parse failure: the block still says exactly which command to run with which
     * arguments, so it must stay ABOVE the engine's acceptance threshold. Scoring it below (as the old
     * flat 0.5 did) is what let the semantic parser re-interpret a valid {@code read} block as a
     * {@code bash} execution of prose.
     */
    private static final double MISSING_REASON_MULTIPLIER = 0.95;

    /** What the time a parse took is measured on. */
    private final Ticker ticker;

    /** @param ticker what the time a parse took is measured on */
    public ActionBlockParser(Ticker ticker) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    @Override
    public ParsedResponse parse(String response, ParsingContext context) {
        long startTime = ticker.nanos();
        if (response == null || response.trim().isEmpty()) {
            return ParsedResponse.emptyResponse(ParsedResponse.ParsingStrategy.ACTION_BLOCK, response,
                                                ticker.since(startTime).toMillis());
        }
        List<ParsedAction> actions = parseStrictActionBlocks(response, context);
        if (actions.isEmpty()) {
            actions = parseFlexibleActionBlocks(response, context);
        }
        if (actions.isEmpty()) {
            return new ParsedResponse.Builder(ParsedResponse.ParseResult.FORMAT_ERROR,
                                            ParsedResponse.ParsingStrategy.ACTION_BLOCK, response)
                .addError("No valid ACTION_START/ACTION_END blocks found")
                .addError("Expected format: ACTION_START\\nCOMMAND: command\\nARGS: args\\nREASON: reason\\nACTION_END")
                .setProcessingTime(ticker.since(startTime).toMillis())
                .build();
        }
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.SUCCESS,
                                          ParsedResponse.ParsingStrategy.ACTION_BLOCK, response)
            .addActions(actions)
            .setConfidence(ActionValidation.averageConfidence(actions))
            .setProcessingTime(ticker.since(startTime).toMillis())
            .build();
    }

    private List<ParsedAction> parseStrictActionBlocks(String response, ParsingContext context) {
        List<ParsedAction> actions = new ArrayList<>();
        Matcher strictMatcher = ACTION_BLOCK_PATTERN.matcher(response);
        while (strictMatcher.find()) {
            ParsedAction action = parseStrictActionBlock(strictMatcher, context);
            if (action != null) {
                actions.add(action);
            }
        }
        return actions;
    }

    private ParsedAction parseStrictActionBlock(Matcher matcher, ParsingContext context) {
        VerbLine verbLine = VerbLine.of(matcher.group(1));
        String   command  = verbLine.verb();
        // Group 2 is the ARGS_BEGIN/ARGS_END payload, group 3 the single "ARGS:" payload; exactly one
        // of the two alternatives matched.
        String payload   = matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
        String argsStr   = verbLine.argumentsWith(payload.trim());
        String reasoning = matcher.group(4).trim();
        if (command.isEmpty() || reasoning.isEmpty()) {
            return null;
        }

        return validated(command, BlockArguments.read(argsStr, command), STRICT_BASE_CONFIDENCE, context)
            .setReasoning(reasoning)
            .addMetadata("parser", "action_block_strict")
            .addMetadata("args_string", argsStr)
            .build();
    }

    private List<ParsedAction> parseFlexibleActionBlocks(String response, ParsingContext context) {
        List<ParsedAction> actions = new ArrayList<>();
        
        Matcher flexibleMatcher = FLEXIBLE_ACTION_PATTERN.matcher(response);
        while (flexibleMatcher.find()) {
            String blockContent = flexibleMatcher.group(1);
            ParsedAction action = parseFlexibleBlock(blockContent, context);
            if (action != null) {
                actions.add(action);
            }
        }
        
        return actions;
    }
    
    /**
     * Whether an {@code ARGS:} payload stopped at a label that belongs inside it.
     *
     * <p>A payload runs to the next structural label, which is what lets it span lines. A file
     * being written can contain such a line -- {@code COMMAND: the verb} in a document about this
     * tool is the obvious one -- and the payload then ends there, with the rest of the content
     * read as the block's own fields. The file was written truncated and the action reported
     * success, which is the worst of the three things that could happen.</p>
     *
     * <p>A reason label is the ordinary end of a payload and means nothing is wrong. Any other one
     * means the block cannot be read as written, and the model is told to delimit it instead.</p>
     *
     * @param blockContent the whole block
     * @param payloadEnd   where the payload match ended
     * @return whether what follows is a label that should have been part of the payload
     */
    private static boolean wasCutShort(String blockContent, int payloadEnd) {
        Matcher label = LEADING_LABEL.matcher(blockContent.substring(payloadEnd));
        if (!label.find()) {
            return false;
        }
        String found = label.group().trim().toUpperCase(java.util.Locale.ROOT);
        return !(found.startsWith("REASON") || found.startsWith("WHY")
                 || found.startsWith("ACTION_END"));
    }

    /** The refusal a block whose payload was cut short is reported as. */
    private ParsedAction truncatedPayload(String command, String blockContent) {
        return new ParsedAction.Builder(command)
            .setReasoning("")
            .setConfidence(0.0)
            .setValidation(ParsedAction.ValidationResult.INVALID_PARAMETERS,
                    "The ARGS payload contains a line that reads as one of this format's own "
                    + "labels, so it cannot be told apart from the end of the payload. Send it "
                    + "between ARGS_BEGIN and ARGS_END instead.")
            .addMetadata("parser", "action_block_flexible")
            .addMetadata("block_content", blockContent)
            .build();
    }

    /**
     * Reads a block that does not match the strict layout, field by field.
     *
     * <p>Confidence is derived from the validation outcome, as for the other structured strategies,
     * rather than from the presence of prose: a block naming an available command with usable
     * parameters is trustworthy without a REASON line, while one whose parameters are missing must
     * fall below the engine's acceptance threshold.</p>
     */
    private ParsedAction parseFlexibleBlock(String blockContent, ParsingContext context) {
        Matcher commandMatcher = COMMAND_PATTERN.matcher(blockContent);
        if (!commandMatcher.find()) {
            return null; // Command is required
        }
        VerbLine verbLine = VerbLine.of(commandMatcher.group(1));
        String   command  = verbLine.verb();
        Payload  payload  = Payload.in(blockContent);
        if (payload.wasCutShortIn(blockContent)) {
            return truncatedPayload(command, blockContent);
        }
        String argsStr   = verbLine.argumentsWith(payload.text());
        String reasoning = reasonIn(blockContent);
        double base      = reasoning.isEmpty() ? FLEXIBLE_BASE_CONFIDENCE * MISSING_REASON_MULTIPLIER
                                               : FLEXIBLE_BASE_CONFIDENCE;
        return validated(command, BlockArguments.read(argsStr, command), base, context)
            .setReasoning(reasoning)
            .addMetadata("parser", "action_block_flexible")
            .addMetadata("args_string", argsStr)
            .addMetadata("block_content", blockContent)
            .build();
    }

    /**
     * An action for a block's command and parameters, with its validation recorded and its
     * confidence scaled by it.
     */
    private static ParsedAction.Builder validated(String command, Map<String, Object> parameters,
                                                  double baseConfidence, ParsingContext context) {
        ParsedAction.ValidationResult validation =
                ActionValidation.ofWrittenAction(command, parameters, context);
        return new ParsedAction.Builder(command)
            .setParameters(parameters)
            .setConfidence(ActionValidation.penalized(baseConfidence, validation))
            .setValidation(validation, ActionValidation.messageFor(validation, command));
    }

    /** The block's rationale, empty when it gives none. */
    private static String reasonIn(String blockContent) {
        Matcher reasonMatcher = REASON_PATTERN.matcher(blockContent);
        return reasonMatcher.find() ? reasonMatcher.group(1).trim() : "";
    }

    /**
     * Where a block's argument payload is.
     *
     * <p>An explicit {@code ARGS_BEGIN}/{@code ARGS_END} block wins over the {@code ARGS:} label, so
     * a payload containing label-like lines survives intact.</p>
     *
     * @param text      the payload, trimmed; empty when the block carries none
     * @param inlineEnd where an {@code ARGS:} payload's match ended, or {@code -1} when the payload
     *                  was delimited or absent
     */
    private record Payload(String text, int inlineEnd) {

        static Payload in(String blockContent) {
            Matcher delimited = DELIMITED_ARGS_PATTERN.matcher(blockContent);
            if (delimited.find()) {
                return new Payload(delimited.group(1).trim(), -1);
            }
            Matcher inline = ARGS_PATTERN.matcher(blockContent);
            if (inline.find()) {
                return new Payload(inline.group(1).trim(), inline.end());
            }
            return new Payload("", -1);
        }

        boolean wasCutShortIn(String blockContent) {
            return inlineEnd >= 0 && wasCutShort(blockContent, inlineEnd);
        }
    }

    /**
     * The parameters an ACTION block's fields amount to, for a reader outside the parse itself.
     *
     * <h2>Why the recovery path asks this class</h2>
     *
     * <p>A loop of {@link ReplyRecovery}'s own that takes the first line after {@code ARGS:} and
     * stops would recover every block whose payload spans lines -- the content of a file being
     * written, a diff, an edit -- truncated to its first line and then run it, so a recovery could
     * silently write a one-line file. The payload rules belong here, with the format they describe,
     * and this is the one reader for them.</p>
     *
     * @param blockContent the text between {@code ACTION_START} and {@code ACTION_END}
     * @param command      the verb the block named
     * @return the parameters, empty when the block carries no arguments
     */
    static Map<String, Object> argumentsIn(String blockContent, String command) {
        return BlockArguments.read(Payload.in(blockContent).text(), command);
    }

    @Override
    public String getStrategyName() {
        return "ACTION Block Parser";
    }
    
    @Override
    public int getPriority() {
        return 0; // First: the ACTION block is the format the chat prompt asks for
    }
    
    @Override
    public boolean canHandle(String response) {
        return response != null && 
               response.contains("ACTION_START") && 
               response.contains("ACTION_END");
    }
    
    @Override
    public double getExpectedConfidence() {
        return 0.8; // Good confidence for structured blocks
    }
    
    @Override
    public String getParsingErrorDetails(String response) {
        return "Failed to parse ACTION block format. Expected format:\n" +
               "ACTION_START\n" +
               "COMMAND: command_name\n" +
               "ARGS: arg1, arg2, arg3\n" +
               "REASON: Brief explanation\n" +
               "ACTION_END";
    }
    
    @Override
    public String[] getExampleFormats() {
        return new String[] {
            "ACTION_START\nCOMMAND: read\nARGS: src/Main.java\nREASON: Read the main class file\nACTION_END",
            "ACTION_START\nCOMMAND: grep\nARGS: pattern=class.*, path=src/\nREASON: Find class definitions\nACTION_END",
            "ACTION_START\nCOMMAND: bash\nARGS: ls -la\nREASON: List directory contents\nACTION_END",
            // Multi-line payload: the file path on the ARGS line, the content on the lines after it.
            "ACTION_START\nCOMMAND: write\nARGS: notes.md\nfirst line\nsecond line\nREASON: Save the notes\nACTION_END"
        };
    }
}