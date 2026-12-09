package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Main engine that coordinates multiple parsing strategies to extract actions from AI responses.
 * Tries each registered strategy in priority order and keeps the best structured result.
 *
 * <p>Not thread-safe: the tallies are plain counters. Each caller keeps its own engine.</p>
 */
public final class ResponseParsingEngine {

    /** The confidence at which a result ends the search and a recovered one is trusted. */
    private static final double CONFIDENCE_THRESHOLD = 0.7;

    /**
     * Metadata key set on a result that ONLY a natural-language fallback could produce. Such a result
     * is returned with {@link ParsedResponse.ParseResult#FORMAT_ERROR} and its (guessed) actions still
     * attached for diagnostics; callers must treat it as "the model did not emit an action", never as
     * an executable request.
     */
    public static final String FALLBACK_ONLY_METADATA = "fallback_only";

    /**
     * Metadata key set on a {@link ParsedResponse.ParseResult#SECURITY_ERROR} whose actions were
     * read and then refused one by one. A reply refused as a whole -- one that looked like prompt
     * injection, or was too long to parse -- has no action to refuse and does not carry it, so a
     * caller can tell "the model asked for something the screen will not run" apart from "the
     * reply itself was refused".
     */
    public static final String REFUSED_ACTIONS_METADATA = "refused_actions";

    /**
     * Whether {@code response} holds actions the screen refused (see
     * {@link #REFUSED_ACTIONS_METADATA}).
     *
     * @param response the parsed response to inspect (may be {@code null})
     * @return true when the reply asked for actions and every one of them was refused
     */
    public static boolean refusedActions(ParsedResponse response) {
        return response != null
            && response.getResult() == ParsedResponse.ParseResult.SECURITY_ERROR
            && Boolean.TRUE.equals(response.getMetadata().get(REFUSED_ACTIONS_METADATA));
    }

    /**
     * Whether {@code response} is a fallback-only parse (see {@link #FALLBACK_ONLY_METADATA}).
     *
     * @param response the parsed response to inspect (may be {@code null})
     * @return true when no structured action format was found in the AI response
     */
    public static boolean isFallbackOnly(ParsedResponse response) {
        return response != null
            && Boolean.TRUE.equals(response.getMetadata().get(FALLBACK_ONLY_METADATA));
    }

    private final Set<String> commandNames;
    private final List<ParsingStrategy> strategies;
    private final DebugLogger debugLogger;
    private final StrategyRun strategyRun;
    private final ActionScreen actionScreen;
    /** What the time a parse took is measured on. */
    private final Ticker ticker;

    /** Reads a reply recovered after the circuit breaker opened, without the other strategies. */
    private final JSONSchemaParser jsonParser;

    // Resilience components
    private final SecurityValidator securityValidator;
    private final CircuitBreaker circuitBreaker;
    private final ReplyRecovery replyRecovery;

    // Statistics tracking
    private int totalParses = 0;
    private int successfulParses = 0;
    private int fallbackUses = 0;
    private int recoveryAttempts = 0;

    /**
     * An engine with every strategy, the security screen, a circuit breaker and error recovery.
     *
     * @param commandNames the names of the commands an action may run, read at every parse, so a
     *                     live view of a registry's names sees the commands registered after this
     * @param safeguards   the run's safety policy, which every parsed action is screened against
     * @param ticker       what the circuit breaker's wait after repeated failures, and the time
     *                     each parse took, are measured on
     */
    public ResponseParsingEngine(Set<String> commandNames, Safeguards safeguards, Ticker ticker) {
        this.commandNames = Objects.requireNonNull(commandNames, "commandNames");
        this.debugLogger = DebugLogger.getInstance();
        this.securityValidator = new SecurityValidator(safeguards);
        this.circuitBreaker = CircuitBreaker.defaultInstance(ticker);
        this.replyRecovery = new ReplyRecovery();
        this.ticker = ticker;
        this.jsonParser = new JSONSchemaParser(safeguards.rules(), ticker);
        this.strategies = initializeStrategies(jsonParser, ticker);
        this.strategyRun = new StrategyRun(strategies, CONFIDENCE_THRESHOLD, debugLogger);
        this.actionScreen = new ActionScreen(securityValidator, debugLogger);

        debugLogger.debug("ResponseParsingEngine",
            String.format("Initialized with %d strategies, confidence threshold: %.2f, resilience components enabled",
                         strategies.size(), CONFIDENCE_THRESHOLD));
    }

    /** Every strategy, in priority order, each timing its parse on {@code ticker}. */
    private static List<ParsingStrategy> initializeStrategies(JSONSchemaParser jsonParser,
                                                              Ticker ticker) {
        return Stream.<ParsingStrategy>of(
                new ActionBlockParser(ticker),
                jsonParser,
                new ToolCallParser(ticker),
                new XMLActionParser(ticker),
                new SemanticParser(ticker),
                new FuzzyParser(ticker))
            .sorted(Comparator.comparingInt(ParsingStrategy::getPriority))
            .toList();
    }

    /**
     * Main parsing method that attempts to extract actions from an AI response.
     * Uses the multi-tier approach with intelligent fallbacks and resilience features.
     *
     * <p>Reading untrusted model text must never abort the caller's turn, so this is the boundary
     * at which any failure of the parse becomes a FORMAT error: a malformed model response can only
     * ever cost one re-prompt. Each item is contained where it runs and costs only itself: a
     * strategy's reading, the screening of one action, one recovery strategy, and the reading of a
     * recovered reply. What this boundary catches is anything else around them, such as the
     * refinement of a result, which reads the same untrusted text.</p>
     *
     * @param aiResponse  the model's reply
     * @param userRequest what the user asked
     * @return what the reply asks for, or why it could not be read
     */
    public ParsedResponse parseResponse(String aiResponse, String userRequest) {
        totalParses++;
        long startTime = ticker.nanos();
        debugLogger.debug("ResponseParsingEngine",
            "Starting parse attempt " + totalParses + " for response: " +
            (aiResponse != null ? aiResponse.substring(0, Math.min(100, aiResponse.length())) + "..." : "null"));

        if (!securityValidator.isResponseSafe(aiResponse)) {
            return recorded(new ParsedResponse.Builder(ParsedResponse.ParseResult.SECURITY_ERROR,
                                            ParsedResponse.ParsingStrategy.JSON_SCHEMA, aiResponse)
                .addError("Response failed security validation")
                .addError("Potential security threat detected in AI response")
                .setProcessingTime(elapsedMs(startTime))
                .build());
        }
        ParsingContext context = buildParsingContext(userRequest);
        try {
            return recorded(parseThroughBreaker(aiResponse, context, startTime));
        } catch (RuntimeException e) {
            debugLogger.error("ResponseParsingEngine", "Unexpected failure while parsing AI response", e);
            return recorded(UnparseableReply.failedUnexpectedly(aiResponse, elapsedMs(startTime), e));
        }
    }

    /** Parses under the circuit breaker, recovering what it can when the breaker is open. */
    private ParsedResponse parseThroughBreaker(String aiResponse, ParsingContext context, long startTime) {
        try {
            return circuitBreaker.execute(() -> parseWithStrategies(aiResponse, context, startTime));
        } catch (CircuitBreaker.CircuitBreakerException e) {
            debugLogger.warn("ResponseParsingEngine", "Circuit breaker open - falling back to error recovery");
            return handleCircuitBreakerFailure(aiResponse, context, startTime, e.getMessage());
        }
    }

    /**
     * Writes the full diagnostic for an outcome somebody would want to debug.
     *
     * <p>Every exit from {@link #parseResponse} passes through here. A parse that succeeded with
     * confidence is not interesting and is left to the per-strategy debug lines already logged; a
     * failure, or a result the engine itself is unsure of, is exactly the case where the strategy,
     * the confidence, the errors and the metadata are worth having together in one place.</p>
     *
     * @param response the outcome about to be returned
     * @return the same response, unchanged
     */
    private ParsedResponse recorded(ParsedResponse response) {
        if (response != null && (!response.isSuccessful() || response.isLowConfidence())) {
            debugLogger.debug("ResponseParsingEngine", response.getDiagnosticInfo());
        }
        return response;
    }

    /**
     * Parses a reply with the strategies, then refines, screens and, when nothing usable was read,
     * recovers it.
     */
    private ParsedResponse parseWithStrategies(String aiResponse, ParsingContext context, long startTime) {
        StrategyRun.Pick pick = strategyRun.bestOf(aiResponse, context);
        ParsedResponse result = pick.result();
        // Whether the winner is only an inference over prose; captured before post-processing,
        // which rebuilds the response.
        boolean fallbackOnly = result != null && !StrategyRun.isStructured(result);
        if (result != null && result.isSuccessful()) {
            result = actionScreen.screened(ActionRefinement.refined(result, context, pick.strategy()), context);
        }
        // A structured reply the screen refused was read correctly: recovery has nothing to repair,
        // and replacing the refusal would tell the model its correct block was malformed. A refused
        // GUESS over prose is not something the model asked for, so it is not reported as refused.
        if (!fallbackOnly && refusedActions(result)) {
            return result;
        }
        if (result == null || !result.isSuccessful()) {
            String originalError = result != null ? String.join("; ", result.getErrors()) : "All parsing strategies failed";
            result = attemptErrorRecovery(aiResponse, context, startTime, originalError);
        } else if (fallbackOnly) {
            // The model answered in prose: a FORMAT error lets the caller re-prompt for the
            // documented format instead of silently executing an invented command.
            result = FallbackOnly.marked(result);
        }
        countOutcome(result, pick.strategy(), startTime);
        return result;
    }

    /**
     * Counts a parse from what is RETURNED, after the fallback-only demotion has had its say: a
     * model answering in prose is reported to the caller as unparseable and must not be counted as
     * parsed.
     */
    private void countOutcome(ParsedResponse result, ParsingStrategy usedStrategy, long startTime) {
        if (result != null && result.isSuccessful()) {
            successfulParses++;
            if (usedStrategy != null && usedStrategy.isFallbackStrategy()) {
                fallbackUses++;
            }
        }
        debugLogger.debug("ResponseParsingEngine",
            String.format("Parse completed in %dms. Success rate: %.2f%% (%d/%d), Fallback usage: %.2f%%",
                         elapsedMs(startTime),
                         (double) successfulParses / totalParses * 100,
                         successfulParses, totalParses,
                         (double) fallbackUses / totalParses * 100));
    }

    /**
     * @param startTime the ticker's reading when the parse began
     * @return how many milliseconds the parse has taken since
     */
    private long elapsedMs(long startTime) {
        return ticker.since(startTime).toMillis();
    }

    /**
     * The context a reply is read in: the request, the working directory and the commands that can
     * run. No session information is added; nothing reads it.
     */
    private ParsingContext buildParsingContext(String userRequest) {
        return new ParsingContext.Builder(userRequest)
            .workingDirectory(System.getProperty("user.dir"))
            .setAvailableCommands(commandNames)
            .build();
    }

    /**
     * Attempts error recovery when all parsing strategies fail.
     *
     * <p>A recovered parse is a REPAIR of the model's output, not the model's own action, so it is
     * only trusted while it still clears the acceptance threshold, and only then is the recovery
     * recorded as accepted.</p>
     */
    private ParsedResponse attemptErrorRecovery(String aiResponse, ParsingContext context,
                                                long startTime, String originalError) {
        recoveryAttempts++;
        debugLogger.debug("ReplyRecovery", "Attempting error recovery #" + recoveryAttempts);
        ReplyRecovery.RecoveryResult recovery = replyRecovery.attemptRecovery(
            aiResponse, context, originalError);
        if (!recovery.isSuccess()) {
            return UnparseableReply.report(aiResponse, context, elapsedMs(startTime), strategies);
        }
        debugLogger.info("ReplyRecovery", "Recovery successful: " + recovery.getStrategy());
        try {
            ParsedResponse recovered = parseWithStrategies(recovery.getRecoveredResponse(), context, startTime);
            ParsedResponse kept = guardRecoveredConfidence(recovered, recovery.getStrategy());
            if (kept != null && kept.isSuccessful()) {
                replyRecovery.recordAccepted(originalError, recovery.getStrategy());
            }
            return kept;
        } catch (RuntimeException e) {
            // The recovered reply is a repair of untrusted text, such as a path the file system
            // cannot represent: when it cannot be read, the original failure stands.
            debugLogger.warn("ReplyRecovery", "Failed to parse recovered response", e);
            return UnparseableReply.report(aiResponse, context, elapsedMs(startTime), strategies);
        }
    }

    /**
     * Refuses a recovered action that is only a guess.
     *
     * <p>Recovery's last-resort strategy always succeeds, by emitting a parameterless
     * {@code {"action":"read"}} at confidence 0.1. Accepting that turns every unparseable answer
     * into a fabricated read the harness executes and then reports as a failed step, so below the
     * threshold the turn is re-prompted for format instead.</p>
     *
     * <p>Applied on both recovery paths, including the circuit-breaker path, which is reached only
     * after five consecutive failures -- precisely when the model is least likely to be producing
     * something worth running.</p>
     *
     * @param recovered what recovery produced
     * @param strategy  the strategy that produced it, for the log line and the caller's message
     * @return {@code recovered} unchanged, or a fallback-only re-labelling of it
     */
    private ParsedResponse guardRecoveredConfidence(ParsedResponse recovered, String strategy) {
        if (recovered != null && recovered.isSuccessful()
                && recovered.getConfidence() < CONFIDENCE_THRESHOLD) {
            debugLogger.warn("ReplyRecovery", String.format(
                "Discarding low-confidence recovered action (%.2f < %.2f) from strategy '%s'",
                recovered.getConfidence(), CONFIDENCE_THRESHOLD, strategy));
            return FallbackOnly.marked(recovered,
                "Recovered action from '" + strategy + "' was below the confidence threshold");
        }
        return recovered;
    }

    /**
     * Handles circuit breaker failures with graceful degradation: the recovered reply is read by the
     * JSON parser alone, without going through the strategies again.
     */
    private ParsedResponse handleCircuitBreakerFailure(String aiResponse, ParsingContext context,
                                                       long startTime, String errorMessage) {
        debugLogger.warn("CircuitBreaker", "Handling circuit breaker failure: " + errorMessage);
        ReplyRecovery.RecoveryResult recovery = replyRecovery.attemptRecovery(
            aiResponse, context, "Circuit breaker open");
        if (recovery.isSuccess()) {
            Optional<ParsedResponse> result = readRecovered(recovery.getRecoveredResponse(), context);
            if (result.isPresent() && result.get().isSuccessful()) {
                return guardRecoveredConfidence(result.get(), recovery.getStrategy());
            }
        }
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.FORMAT_ERROR,
                                        ParsedResponse.ParsingStrategy.JSON_SCHEMA, aiResponse)
            .addError("Parsing service temporarily unavailable (circuit breaker open)")
            .addError("Too many consecutive parsing failures detected")
            .addWarning("Service will retry automatically after cooldown period")
            .setProcessingTime(elapsedMs(startTime))
            .build();
    }

    /**
     * The recovered reply as the JSON parser reads it on the circuit-breaker path.
     *
     * <p>The recovered reply is a repair of untrusted text: when it cannot be read, the breaker's
     * own answer stands.</p>
     *
     * @return the parse, or empty when reading the recovered reply failed
     */
    private Optional<ParsedResponse> readRecovered(String recovered, ParsingContext context) {
        try {
            return Optional.of(jsonParser.parse(recovered, context));
        } catch (RuntimeException e) {
            debugLogger.warn("ReplyRecovery", "Failed to parse recovered response", e);
            return Optional.empty();
        }
    }
}
