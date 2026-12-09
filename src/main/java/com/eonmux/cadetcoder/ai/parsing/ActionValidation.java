package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.ai.parsing.ParsedAction.ValidationResult;

import java.util.List;
import java.util.Map;

/**
 * The checks a strategy applies to an action it has read, what their outcome costs the action's
 * confidence, and what the action is told about it.
 *
 * <h2>Why the strategies share one copy</h2>
 *
 * <p>Every strategy asks the same two questions -- does a registered command answer to this verb,
 * and does a command that needs a path have one -- and scales its confidence by the same factors so
 * that an action failing either lands below the engine's acceptance threshold. The thresholds only
 * mean something while every strategy scores the same outcome the same way.</p>
 */
final class ActionValidation {

    private ActionValidation() {}

    /**
     * Validates an action whose arguments were written out, so a missing path is a defect.
     *
     * @param command    the command the action names
     * @param parameters its parameters
     * @param context    what the engine knows about this turn
     * @return {@code INVALID_COMMAND}, {@code INVALID_PARAMETERS} or {@code VALID}
     */
    static ValidationResult ofWrittenAction(String command, Map<String, Object> parameters,
                                            ParsingContext context) {
        return outcome(command, parameters, context, ValidationResult.INVALID_PARAMETERS);
    }

    /**
     * Validates an action recovered from prose, where a missing path is something still to be
     * inferred rather than a defect.
     *
     * @param command    the command the action names
     * @param parameters its parameters
     * @param context    what the engine knows about this turn
     * @return {@code INVALID_COMMAND}, {@code REQUIRES_INFERENCE} or {@code VALID}
     */
    static ValidationResult ofInferredAction(String command, Map<String, Object> parameters,
                                             ParsingContext context) {
        return outcome(command, parameters, context, ValidationResult.REQUIRES_INFERENCE);
    }

    private static ValidationResult outcome(String command, Map<String, Object> parameters,
                                            ParsingContext context, ValidationResult whenPathMissing) {
        if (!context.getAvailableCommands().isEmpty() && !context.isCommandAvailable(command)) {
            return ValidationResult.INVALID_COMMAND;
        }
        if (FilePathRule.requiresPath(command) && !FilePathRule.isSatisfiedBy(parameters)) {
            return whenPathMissing;
        }
        return ValidationResult.VALID;
    }

    /**
     * Scales a confidence by what validation found. A structurally sound action that names an
     * unknown command or lacks what it needs must land below the engine's acceptance threshold so
     * the turn is re-prompted; a valid one keeps its score so a guess never displaces it.
     *
     * @param confidence the confidence the action earned by its form
     * @param validation the validation outcome
     * @return the scaled confidence, clamped to [0.0, 1.0]
     */
    static double penalized(double confidence, ValidationResult validation) {
        double factor = switch (validation) {
            case INVALID_COMMAND    -> 0.3;
            case INVALID_PARAMETERS -> 0.5;
            case SECURITY_RISK      -> 0.2;
            case REQUIRES_INFERENCE -> 0.7;
            case VALID, PATH_ERROR  -> 1.0;
        };
        return Math.max(0.0, Math.min(1.0, confidence * factor));
    }

    /**
     * What an action is told about a validation outcome.
     *
     * @param validation the outcome
     * @param command    the command the action names
     * @return the message, or {@code null} for an outcome that needs none; a strategy that infers
     *         parameters words {@code REQUIRES_INFERENCE} itself
     */
    static String messageFor(ValidationResult validation, String command) {
        return switch (validation) {
            case INVALID_COMMAND    -> "Command '" + command + "' is not available";
            case INVALID_PARAMETERS -> "Missing or invalid parameters for command '" + command + "'";
            case SECURITY_RISK      -> "Command '" + command + "' poses potential security risks";
            case PATH_ERROR         -> "Invalid file path specified";
            case VALID, REQUIRES_INFERENCE -> null;
        };
    }

    /**
     * The confidence of a reply that carried several actions.
     *
     * @param actions the actions read from it
     * @return their mean confidence, {@code 0.0} when there are none
     */
    static double averageConfidence(List<ParsedAction> actions) {
        if (actions.isEmpty()) {
            return 0.0;
        }
        double total = 0.0;
        for (ParsedAction action : actions) {
            total += action.getConfidence();
        }
        return total / actions.size();
    }
}
