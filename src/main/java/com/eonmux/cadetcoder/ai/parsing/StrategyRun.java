package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.logging.DebugLogger;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Tries the parsing strategies on a reply in priority order and keeps the best structured result.
 *
 * <p>The winning strategy is the one with the highest confidence, NOT the last one that happened
 * to succeed. Both natural-language fallbacks ({@link SemanticParser}, {@link FuzzyParser}) accept
 * any non-empty string, so unconditionally overwriting the stored result would routinely replace a
 * perfectly good structured parse with a guess - most dangerously, an ACTION block missing only its
 * {@code REASON:} line would be re-read by the semantic parser as a {@code bash} execution of a
 * shell string synthesised from the model's prose. Two rules prevent that: a stored result is only
 * replaced by a STRICTLY better one, and once a structured parser has produced actions the
 * fallbacks are not consulted at all.</p>
 *
 * <p>An ACTION block that produced actions ends the search, whatever its confidence. It is the
 * format the chat prompt asks for, so the block is the model's request, and its own validation
 * decides the turn. A block that names an unknown command scores low, and a JSON object that
 * the reply only quotes, or carries as the block's content, would otherwise outscore it.</p>
 *
 * <p>Holds no state between runs; safe to share between threads if the strategies are.</p>
 */
final class StrategyRun {

    /**
     * Strategies that read an explicitly-formatted action out of the response rather than inferring
     * one from prose. Only these count as a genuine tool request.
     */
    private static final Set<ParsedResponse.ParsingStrategy> STRUCTURED_STRATEGIES =
        EnumSet.of(ParsedResponse.ParsingStrategy.JSON_SCHEMA,
                   ParsedResponse.ParsingStrategy.ACTION_BLOCK,
                   ParsedResponse.ParsingStrategy.TOOL_CALL,
                   ParsedResponse.ParsingStrategy.XML_ACTION);

    private final List<ParsingStrategy> strategies;
    private final double confidenceThreshold;
    private final DebugLogger debugLogger;

    /**
     * What a run settled on.
     *
     * @param result   the best result, or {@code null} when no strategy succeeded
     * @param strategy the strategy that produced it, or {@code null} with it
     */
    record Pick(ParsedResponse result, ParsingStrategy strategy) {

        private static final Pick NONE = new Pick(null, null);
    }

    /**
     * @param strategies          the strategies, in the order they are tried
     * @param confidenceThreshold the confidence at which a result ends the search
     * @param debugLogger         where each attempt is logged
     */
    StrategyRun(List<ParsingStrategy> strategies, double confidenceThreshold, DebugLogger debugLogger) {
        this.strategies = List.copyOf(strategies);
        this.confidenceThreshold = confidenceThreshold;
        this.debugLogger = debugLogger;
    }

    /**
     * Whether the result came from a structured (non-inferring) parsing strategy.
     *
     * @param response the result, may be {@code null}
     * @return whether a structured strategy produced it
     */
    static boolean isStructured(ParsedResponse response) {
        return response != null && STRUCTURED_STRATEGIES.contains(response.getStrategyUsed());
    }

    /**
     * Runs the strategies on a reply.
     *
     * @param aiResponse the reply
     * @param context    what the engine knows about this turn
     * @return the best result and the strategy that produced it
     */
    Pick bestOf(String aiResponse, ParsingContext context) {
        Pick best = Pick.NONE;
        boolean structuredActionsFound = false;
        for (ParsingStrategy strategy : strategies) {
            // HARD RULE: a structured format that parsed into actions is authoritative. Never let a
            // natural-language fallback reinterpret it.
            if (structuredActionsFound && strategy.isFallbackStrategy()) {
                debugLogger.debug("ResponseParsingEngine", "Skipping fallback " + strategy.getStrategyName()
                    + " - a structured strategy already produced actions");
                continue;
            }
            ParsedResponse strategyResult = attempt(strategy, aiResponse, context);
            if (strategyResult == null || !strategyResult.isSuccessful()) {
                continue;
            }
            if (isRequestedFormat(strategyResult) && strategyResult.hasActions()) {
                return new Pick(strategyResult, strategy);
            }
            structuredActionsFound |= isStructured(strategyResult) && strategyResult.hasActions();
            best = better(best, new Pick(strategyResult, strategy));
            if (best.result().getConfidence() >= confidenceThreshold) {
                break;
            }
        }
        return best;
    }

    /**
     * One strategy's reading of the reply.
     *
     * <p>The boundary of one reader. The reply is untrusted text and each strategy reads it on its
     * own, so a defect one strategy hits on unusual output costs only that strategy's reading: it
     * is logged once, with the strategy's name, and the other strategies still read the reply.</p>
     *
     * @return the result, or {@code null} when the strategy cannot read this reply
     */
    private ParsedResponse attempt(ParsingStrategy strategy, String aiResponse, ParsingContext context) {
        try {
            if (!strategy.canHandle(aiResponse)) {
                debugLogger.debug("ResponseParsingEngine", strategy.getStrategyName() + " cannot handle this response");
                return null;
            }
            debugLogger.debug("ResponseParsingEngine", "Attempting parse with " + strategy.getStrategyName());
            return strategy.parse(aiResponse, context);
        } catch (RuntimeException e) {
            debugLogger.error("ResponseParsingEngine", "Strategy " + strategy.getStrategyName()
                + " failed on this reply; the other strategies still read it", e);
            return null;
        }
    }

    /** Whether the result is in the ACTION block format, which the chat prompt asks for. */
    private static boolean isRequestedFormat(ParsedResponse response) {
        return response.getStrategyUsed() == ParsedResponse.ParsingStrategy.ACTION_BLOCK;
    }

    /** The better of the incumbent and a candidate, logged. */
    private Pick better(Pick incumbent, Pick candidate) {
        double confidence = candidate.result().getConfidence();
        if (isBetterResult(candidate, incumbent)) {
            debugLogger.debug("ResponseParsingEngine", String.format(
                "Parse successful with %s (confidence: %.2f) - new best",
                candidate.strategy().getStrategyName(), confidence));
            return candidate;
        }
        debugLogger.debug("ResponseParsingEngine", String.format(
            "Parse successful with %s (confidence: %.2f) - keeping %s",
            candidate.strategy().getStrategyName(), confidence, incumbent.strategy().getStrategyName()));
        return incumbent;
    }

    /**
     * Whether {@code candidate} should replace the stored best result. A candidate wins only by
     * STRICTLY exceeding the incumbent's confidence; on an exact tie the higher-priority strategy
     * (lower {@link ParsingStrategy#getPriority()}) wins, so a later fallback can never displace an
     * equally-confident structured parse.
     */
    private static boolean isBetterResult(Pick candidate, Pick incumbent) {
        if (incumbent.result() == null || incumbent.strategy() == null) {
            return true;
        }
        double candidateConfidence = candidate.result().getConfidence();
        double incumbentConfidence = incumbent.result().getConfidence();
        if (candidateConfidence > incumbentConfidence) {
            return true;
        }
        if (candidateConfidence < incumbentConfidence) {
            return false;
        }
        return candidate.strategy().getPriority() < incumbent.strategy().getPriority();
    }
}
