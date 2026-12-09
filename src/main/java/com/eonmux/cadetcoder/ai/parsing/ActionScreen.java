package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.util.FailureReason;

import java.util.ArrayList;
import java.util.List;

/**
 * Puts each action of a parsed result through the security screen, dropping the ones it refuses.
 *
 * <p>A result whose every action is refused becomes a {@link ParsedResponse.ParseResult#SECURITY_ERROR}
 * carrying {@link ResponseParsingEngine#REFUSED_ACTIONS_METADATA}; otherwise the result keeps the
 * actions that passed, with the screen's warnings attached.</p>
 */
final class ActionScreen {

    private final SecurityValidator securityValidator;
    private final DebugLogger debugLogger;

    /**
     * @param securityValidator the screen each action passes through
     * @param debugLogger       where refusals are logged
     */
    ActionScreen(SecurityValidator securityValidator, DebugLogger debugLogger) {
        this.securityValidator = securityValidator;
        this.debugLogger = debugLogger;
    }

    /** What the screen made of a result's actions, gathered one action at a time. */
    private static final class Verdicts {
        private final List<ParsedAction> passed = new ArrayList<>();
        private final List<String> violations = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
    }

    /**
     * Screens a result's actions.
     *
     * @param response the result
     * @param context  what the engine knows about this turn
     * @return the result as the screen leaves it; a result without actions is returned unchanged
     */
    ParsedResponse screened(ParsedResponse response, ParsingContext context) {
        if (!response.isSuccessful() || response.getActions().isEmpty()) {
            return response;
        }
        Verdicts verdicts = new Verdicts();
        for (ParsedAction action : response.getActions()) {
            screen(action, context, verdicts);
        }
        if (verdicts.passed.isEmpty()) {
            return new ParsedResponse.Builder(ParsedResponse.ParseResult.SECURITY_ERROR,
                                            response.getStrategyUsed(), response.getOriginalResponse())
                .addError("All actions blocked by security policies")
                .addError(String.join("; ", verdicts.violations))
                .addMetadata(ResponseParsingEngine.REFUSED_ACTIONS_METADATA, true)
                .setProcessingTime(response.getProcessingTimeMs())
                .build();
        }
        ParsedResponse.Builder validatedBuilder = new ParsedResponse.Builder(
            response.getResult(), response.getStrategyUsed(), response.getOriginalResponse())
            .addActions(verdicts.passed);
        verdicts.warnings.forEach(warning -> validatedBuilder.addWarning("Security: " + warning));
        return validatedBuilder
            .setConfidence(response.getConfidence())
            .setProcessingTime(response.getProcessingTimeMs())
            .build();
    }

    /**
     * Screens one action of the reply.
     *
     * <p>Each action is screened on its own, and its parameters are untrusted model text: a screen
     * that fails on one of them refuses that action alone, and the others in the reply are still
     * screened and kept when they pass.</p>
     */
    private void screen(ParsedAction action, ParsingContext context, Verdicts verdicts) {
        SecurityValidator.ValidationResult validation;
        try {
            validation = securityValidator.validateAction(action, context);
        } catch (RuntimeException e) {
            debugLogger.error("SecurityValidator", "Security validation failed for '"
                              + action.getCommand() + "'", e);
            verdicts.violations.add("Security validation failed for '" + action.getCommand() + "': "
                                    + FailureReason.of(e));
            return;
        }
        if (validation.isValid()) {
            verdicts.passed.add(action);
        } else {
            verdicts.violations.addAll(validation.getViolations());
            debugLogger.warn("SecurityValidator",
                "Action blocked: " + action.getCommand() + " - " + validation.getSummary());
        }
        verdicts.warnings.addAll(validation.getWarnings());
    }
}
