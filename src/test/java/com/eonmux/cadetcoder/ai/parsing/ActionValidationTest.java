package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.ai.parsing.ParsedAction.ValidationResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ActionValidationTest {

    private static final ParsingContext CONTEXT = new ParsingContext.Builder("work")
        .setAvailableCommands(Set.of("read", "ls"))
        .build();

    @Test
    void aCommandThatIsNotAvailableIsInvalid() {
        assertThat(ActionValidation.ofWrittenAction("frobnicate", Map.of(), CONTEXT))
            .isEqualTo(ValidationResult.INVALID_COMMAND);
        assertThat(ActionValidation.ofInferredAction("frobnicate", Map.of(), CONTEXT))
            .isEqualTo(ValidationResult.INVALID_COMMAND);
    }

    @Test
    void anyCommandIsAvailableWhenNoneAreListed() {
        ParsingContext unlisted = new ParsingContext.Builder("work").build();

        assertThat(ActionValidation.ofWrittenAction("frobnicate", Map.of(), unlisted))
            .isEqualTo(ValidationResult.VALID);
    }

    @Test
    void aMissingPathIsBadParametersWhenWrittenAndLeftForInferenceWhenInferred() {
        assertThat(ActionValidation.ofWrittenAction("read", Map.of(), CONTEXT))
            .isEqualTo(ValidationResult.INVALID_PARAMETERS);
        assertThat(ActionValidation.ofInferredAction("read", Map.of(), CONTEXT))
            .isEqualTo(ValidationResult.REQUIRES_INFERENCE);
    }

    @Test
    void aCommandWithWhatItNeedsIsValid() {
        assertThat(ActionValidation.ofWrittenAction("read", Map.of("file_path", "a.txt"), CONTEXT))
            .isEqualTo(ValidationResult.VALID);
    }

    @Test
    void confidenceIsScaledByTheOutcomeAndKeptWithinZeroAndOne() {
        assertThat(ActionValidation.penalized(0.9, ValidationResult.VALID)).isEqualTo(0.9);
        assertThat(ActionValidation.penalized(1.0, ValidationResult.INVALID_COMMAND)).isCloseTo(0.3, within(1e-9));
        assertThat(ActionValidation.penalized(1.0, ValidationResult.INVALID_PARAMETERS)).isCloseTo(0.5, within(1e-9));
        assertThat(ActionValidation.penalized(1.0, ValidationResult.SECURITY_RISK)).isCloseTo(0.2, within(1e-9));
        assertThat(ActionValidation.penalized(1.0, ValidationResult.REQUIRES_INFERENCE)).isCloseTo(0.7, within(1e-9));
        assertThat(ActionValidation.penalized(1.5, ValidationResult.VALID)).isEqualTo(1.0);
        assertThat(ActionValidation.penalized(-0.5, ValidationResult.VALID)).isEqualTo(0.0);
    }

    @Test
    void eachFailureHasItsMessageAndAValidActionHasNone() {
        assertThat(ActionValidation.messageFor(ValidationResult.INVALID_COMMAND, "x"))
            .isEqualTo("Command 'x' is not available");
        assertThat(ActionValidation.messageFor(ValidationResult.INVALID_PARAMETERS, "x"))
            .isEqualTo("Missing or invalid parameters for command 'x'");
        assertThat(ActionValidation.messageFor(ValidationResult.SECURITY_RISK, "x"))
            .isEqualTo("Command 'x' poses potential security risks");
        assertThat(ActionValidation.messageFor(ValidationResult.PATH_ERROR, "x"))
            .isEqualTo("Invalid file path specified");
        assertThat(ActionValidation.messageFor(ValidationResult.VALID, "x")).isNull();
    }

    @Test
    void theAverageConfidenceOfNoActionsIsZero() {
        assertThat(ActionValidation.averageConfidence(List.of())).isZero();
    }

    @Test
    void theAverageConfidenceIsTheMean() {
        List<ParsedAction> actions = List.of(
            new ParsedAction.Builder("ls").setConfidence(0.4).build(),
            new ParsedAction.Builder("ls").setConfidence(0.8).build());

        assertThat(ActionValidation.averageConfidence(actions)).isCloseTo(0.6, within(1e-9));
    }
}
