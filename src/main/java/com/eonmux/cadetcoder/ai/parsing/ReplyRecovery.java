package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.util.FailureReason;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages error recovery strategies for failed parsing attempts.
 * Implements learning and adaptation to improve parsing success rates over time.
 *
 * <p>Safe to share between threads: what it has learnt is held in concurrent maps, and the
 * strategies hold no state.</p>
 */
public final class ReplyRecovery {

    /**
     * Renders every recovered action, so that no recovery can be lost to a quote in the text it
     * recovered.
     *
     * <p>The model's own words are never interpolated into a JSON string with
     * {@code String.format}: an ARGS line of {@code grep "TODO" --include="*.java"} would close the
     * JSON string four characters in and the recovered response would fail to parse -- the parse
     * that is supposed to rescue the failed one. A Windows path does it silently, {@code \s} not
     * being a JSON escape at all.</p>
     *
     * <p>{@code ObjectMapper} is safe to share between threads once configured.</p>
     */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The strategies, in order of preference. */
    private static final List<RecoveryStrategy> RECOVERY_STRATEGIES = List.of(
            new JsonCleanupStrategy(),
            new ActionBlockExtractionStrategy(),
            new StructureInferenceStrategy(),
            new FallbackPatternStrategy());

    private final List<RecoveryStrategy> strategies;
    private final DebugLogger debugLogger;
    private final Map<String, Integer> errorPatterns = new ConcurrentHashMap<>();
    private final Map<String, String> successfulRecoveries = new ConcurrentHashMap<>();

    /** A manager that has learnt nothing yet. */
    public ReplyRecovery() {
        this(RECOVERY_STRATEGIES);
    }

    /**
     * A manager that has learnt nothing yet, recovering with the strategies given.
     *
     * @param strategies the strategies, in order of preference
     */
    ReplyRecovery(List<RecoveryStrategy> strategies) {
        this.strategies  = List.copyOf(strategies);
        this.debugLogger = DebugLogger.getInstance();
        debugLogger.debug("ReplyRecovery",
            "Initialized with " + this.strategies.size() + " recovery strategies");
    }

    /**
     * Attempts to recover from a parsing failure using various strategies.
     *
     * <p>The first strategy that produces a candidate wins. Producing one is not the same as
     * recovering: whether the candidate parses into something worth running is decided by the
     * caller, after this returns, and only then is it learnt, through {@link #recordAccepted}.
     * Learnt here, a strategy whose output was then discarded as too low-confidence was remembered
     * as the cure for that error -- and the last-resort strategy, which always produces something
     * and whose confidence of 0.1 can never be accepted, was recorded for every error that reached
     * it.</p>
     *
     * @param originalResponse The response that failed to parse; {@code null} is read as empty
     * @param context The parsing context
     * @param originalError The original parsing error; {@code null} when none was given
     * @return RecoveryResult with success status and potentially recovered content
     */
    public RecoveryResult attemptRecovery(String originalResponse, ParsingContext context,
                                          String originalError) {
        debugLogger.debug("ReplyRecovery",
            "Attempting recovery for parsing failure: " + originalError);
        trackErrorPattern(originalError);

        String response = originalResponse == null ? "" : originalResponse;
        String error    = originalError == null ? "" : originalError;
        for (RecoveryStrategy strategy : strategies) {
            RecoveryResult result = tried(strategy, response, context, error);
            if (result.isSuccess()) {
                debugLogger.info("ReplyRecovery",
                    "Recovery produced a candidate using: " + strategy.getStrategyName());
                return result;
            }
        }
        debugLogger.warn("ReplyRecovery", "All recovery strategies failed");
        return RecoveryResult.failure("All recovery strategies failed");
    }

    /**
     * One strategy's attempt at the reply.
     *
     * <p>Each strategy reads untrusted model text on its own: one that fails is logged with its
     * name and counts as having nothing to offer, and the next strategy is tried.</p>
     */
    private RecoveryResult tried(RecoveryStrategy strategy, String response, ParsingContext context,
                                 String error) {
        try {
            return strategy.recover(response, context, error);
        } catch (RuntimeException e) {
            debugLogger.warn("ReplyRecovery",
                "Recovery strategy '" + strategy.getStrategyName() + "' failed", e);
            return RecoveryResult.failure("Recovery strategy '" + strategy.getStrategyName()
                                          + "' failed: " + FailureReason.of(e));
        }
    }

    private void trackErrorPattern(String error) {
        if (error == null) {
            return;
        }
        String pattern = normalizeErrorMessage(error);
        errorPatterns.merge(pattern, 1, Integer::sum);
        debugLogger.debug("ReplyRecovery",
            "Tracked error pattern: " + pattern + " (count: " + errorPatterns.get(pattern) + ")");
    }

    /**
     * Records a recovery whose result was actually used.
     *
     * <p>Called by whoever accepted it, because that is where acceptance happens: this class can
     * only say what a strategy produced, not whether it turned out to be usable.</p>
     *
     * @param originalError the failure that prompted the recovery
     * @param strategyName  the strategy whose output was accepted
     */
    public void recordAccepted(String originalError, String strategyName) {
        String pattern = normalizeErrorMessage(originalError);
        successfulRecoveries.put(pattern, strategyName);

        debugLogger.debug("ReplyRecovery",
            "Learned successful recovery: " + pattern + " -> " + strategyName);
    }
    
    /** An error message with its numbers, quoted text and spacing made uniform. */
    private static String normalizeErrorMessage(String error) {
        if (error == null) {
            return "unknown";
        }
        return error.toLowerCase()
            .replaceAll("\\d+", "N")
            .replaceAll("'[^']*'", "'X'")
            .replaceAll("\"[^\"]*\"", "\"X\"")
            .replaceAll("\\s+", " ")
            .trim();
    }

    /**
     * Gets recovery statistics for monitoring and debugging.
     *
     * @return a snapshot of the errors seen and the recoveries learnt
     */
    public RecoveryStatistics getStatistics() {
        Map<String, Integer> errorCounts = new HashMap<>(errorPatterns);
        Map<String, String> recoveries = new HashMap<>(successfulRecoveries);
        int totalErrors = errorCounts.values().stream().mapToInt(Integer::intValue).sum();
        return new RecoveryStatistics(errorCounts, recoveries, totalErrors, recoveries.size());
    }

    /**
     * Renders a recovered action in the structured form the JSON parser reads back.
     *
     * @param command    the command verb
     * @param parameters the parameters, entries with a null value omitted
     * @param reasoning  why the action was recovered
     * @param confidence how much the recovering strategy trusts it
     * @return valid JSON, whatever characters the recovered text happens to contain
     */
    private static String actionJson(String command, Map<String, ?> parameters,
                                     String reasoning, double confidence) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("action", command);
        ObjectNode parameterNode = root.putObject("parameters");
        for (Map.Entry<String, ?> parameter : parameters.entrySet()) {
            if (parameter.getValue() != null) {
                parameterNode.set(parameter.getKey(), MAPPER.valueToTree(parameter.getValue()));
            }
        }
        root.put("reasoning", reasoning);
        root.put("confidence", confidence);
        return root.toString();
    }

    /** One way of turning a failed reply into something the JSON parser can read. */
    interface RecoveryStrategy {

        /**
         * @param response the reply, never {@code null}
         * @param context  what the engine knows about this turn
         * @param error    why the reply failed, never {@code null}
         * @return a candidate, or a failure when this strategy has nothing to offer
         */
        RecoveryResult recover(String response, ParsingContext context, String error);

        String getStrategyName();
    }

    /** Strips fences and trailing commas from a reply whose JSON failed, and keeps its first object. */
    private static final class JsonCleanupStrategy implements RecoveryStrategy {

        private static final Pattern JSON_OBJECT = Pattern.compile("\\{[^{}]*(?:\\{[^{}]*\\}[^{}]*)*\\}");

        @Override
        public RecoveryResult recover(String response, ParsingContext context, String error) {
            if (!error.toLowerCase().contains("json")) {
                return RecoveryResult.failure("Not a JSON error");
            }
            String cleaned = response
                .replaceAll("```json\\s*", "").replaceAll("```\\s*$", "")
                .replaceAll(",\\s*}", "}")
                .replaceAll(",\\s*]", "]");
            Matcher matcher = JSON_OBJECT.matcher(cleaned);
            if (matcher.find()) {
                return RecoveryResult.success(matcher.group(), "Extracted and cleaned JSON");
            }
            return RecoveryResult.failure("Could not extract valid JSON");
        }

        @Override
        public String getStrategyName() {
            return "JSON Cleanup";
        }
    }

    /** Reads the first ACTION block in the reply on its own. */
    private static final class ActionBlockExtractionStrategy implements RecoveryStrategy {

        private static final Pattern ACTION_BLOCK = Pattern.compile(
            "ACTION_START\\s*(.*?)\\s*ACTION_END",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE
        );

        /** The verb field, in the spellings the ACTION-block format accepts. */
        private static final Pattern COMMAND_FIELD =
            Pattern.compile("(?:COMMAND|CMD):\\s*([^\\n]+)", Pattern.CASE_INSENSITIVE);

        /** The rationale field, in the same spellings. */
        private static final Pattern REASON_FIELD =
            Pattern.compile("(?:REASON|REASONING|WHY):\\s*([^\\n]+)", Pattern.CASE_INSENSITIVE);

        /** How far a block recovered from a failed parse is trusted. */
        private static final double RECOVERED_BLOCK_CONFIDENCE = 0.6;

        @Override
        public RecoveryResult recover(String response, ParsingContext context, String error) {
            Matcher matcher = ACTION_BLOCK.matcher(response);
            if (matcher.find()) {
                return RecoveryResult.success(convertToStructuredFormat(matcher.group(1).trim()),
                                              "Extracted ACTION block");
            }
            return RecoveryResult.failure("No ACTION blocks found");
        }

        /**
         * Rewrites a recovered ACTION block as the JSON the parser reads back.
         *
         * <h2>Why the block's own reader is asked for the arguments</h2>
         *
         * <p>Walking the block a line at a time and keeping the first line after {@code ARGS:} as
         * the whole argument list loses everything below the first line of a payload that spans
         * lines -- the content of a file being written, a diff, the blocks of a multi-edit -- and
         * loses an {@code ARGS_BEGIN}/{@code ARGS_END} payload entirely because neither marker is a
         * field. The recovered action then runs, so the recovery itself writes the truncated
         * file. {@link ActionBlockParser#argumentsIn} applies the same payload rules
         * the ordinary parse applies, and names the parameters the same way, so what is recovered
         * here is what a block of that shape means anywhere else.</p>
         *
         * @param actionContent the text between {@code ACTION_START} and {@code ACTION_END}
         * @return the action as JSON, or the block unchanged when it names no command
         */
        private static String convertToStructuredFormat(String actionContent) {
            Matcher command = COMMAND_FIELD.matcher(actionContent);
            if (!command.find()) {
                return actionContent;  // Return as-is if we can't parse it
            }
            String verb   = command.group(1).trim();
            Matcher why   = REASON_FIELD.matcher(actionContent);
            String reason = why.find() ? why.group(1).trim() : "Recovered from ACTION block";

            return actionJson(verb, ActionBlockParser.argumentsIn(actionContent, verb), reason,
                              RECOVERED_BLOCK_CONFIDENCE);
        }

        @Override
        public String getStrategyName() {
            return "ACTION Block Extraction";
        }
    }

    /** Builds an action from what the user's request asked for, when the request says. */
    private static final class StructureInferenceStrategy implements RecoveryStrategy {

        @Override
        public RecoveryResult recover(String response, ParsingContext context, String error) {
            String intent = context.inferIntent();
            if ("unknown".equals(intent)) {
                return RecoveryResult.failure("Could not infer structure");
            }
            // An intent with no command of its own reads, the safe default.
            String command = ParsingContext.commandForIntent(intent).orElse("read");
            List<String> filePaths = context.extractPotentialFilePaths();
            String filePath = filePaths.isEmpty() ? null : filePaths.get(0);
            return RecoveryResult.success(
                    actionJson(command, Collections.singletonMap("file_path", filePath),
                               "Inferred from user request", 0.4),
                    "Inferred structure from context");
        }

        @Override
        public String getStrategyName() {
            return "Structure Inference";
        }
    }

    /** The last resort: a parameterless action of the command the context suggests. */
    private static final class FallbackPatternStrategy implements RecoveryStrategy {

        @Override
        public RecoveryResult recover(String response, ParsingContext context, String error) {
            String suggestedCommand = context.suggestCommand();
            if (suggestedCommand == null) {
                suggestedCommand = "read";  // Safest default
            }
            return RecoveryResult.success(
                    actionJson(suggestedCommand, Collections.emptyMap(),
                               "Fallback action due to parsing failure", 0.1),
                    "Generated fallback action");
        }

        @Override
        public String getStrategyName() {
            return "Fallback Pattern";
        }
    }

    /**
     * What one recovery attempt produced. A result carries a recovered response exactly when the
     * attempt succeeded.
     */
    public static final class RecoveryResult {
        private final String recoveredResponse;
        private final String strategy;
        private final String message;

        private RecoveryResult(String recoveredResponse, String strategy, String message) {
            this.recoveredResponse = recoveredResponse;
            this.strategy = strategy;
            this.message = message;
        }

        /**
         * @param recoveredResponse the text the caller should parse instead; never {@code null}
         * @param strategy          what the strategy did to produce it
         * @return a successful result
         */
        public static RecoveryResult success(String recoveredResponse, String strategy) {
            return new RecoveryResult(recoveredResponse, strategy, "Recovery successful");
        }

        /**
         * @param message why nothing was recovered
         * @return a failed result
         */
        public static RecoveryResult failure(String message) {
            return new RecoveryResult(null, null, message);
        }

        public boolean isSuccess() { return recoveredResponse != null; }
        public String getRecoveredResponse() { return recoveredResponse; }
        public String getStrategy() { return strategy; }
        public String getMessage() { return message; }
    }

    /** A snapshot of what a manager has seen and learnt. */
    public static final class RecoveryStatistics {
        private final Map<String, Integer> errorPatterns;
        private final Map<String, String> successfulRecoveries;
        private final int totalErrors;
        private final int recoveredErrors;

        /**
         * @param errorPatterns        normalised error to how often it was seen; copied
         * @param successfulRecoveries normalised error to the strategy learnt for it; copied
         * @param totalErrors          how many errors were seen
         * @param recoveredErrors      how many kinds of error have a learnt recovery
         */
        public RecoveryStatistics(Map<String, Integer> errorPatterns, Map<String, String> successfulRecoveries,
                                  int totalErrors, int recoveredErrors) {
            this.errorPatterns = Collections.unmodifiableMap(new HashMap<>(errorPatterns));
            this.successfulRecoveries = Collections.unmodifiableMap(new HashMap<>(successfulRecoveries));
            this.totalErrors = totalErrors;
            this.recoveredErrors = recoveredErrors;
        }

        public Map<String, Integer> getErrorPatterns() { return errorPatterns; }
        public Map<String, String> getSuccessfulRecoveries() { return successfulRecoveries; }
        public int getTotalErrors() { return totalErrors; }
        public int getRecoveredErrors() { return recoveredErrors; }

        public double getRecoveryRate() {
            return totalErrors > 0 ? (double) recoveredErrors / totalErrors : 0.0;
        }

        @Override
        public String toString() {
            return String.format("RecoveryStats{totalErrors=%d, recovered=%d, rate=%.1f%%}",
                               totalErrors, recoveredErrors, getRecoveryRate() * 100);
        }
    }
}
