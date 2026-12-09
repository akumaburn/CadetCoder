package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

/**
 * Reading a recovered reply is one repair of untrusted text: when it fails, the failure the reply
 * had stands, on the ordinary path and on the circuit-breaker path alike.
 */
class ArecoveredReplyThatCannotBeReadLeavesTheOriginalFailureTest {

    private static final String BLOCK = "ACTION_START\nCOMMAND: ls\nARGS: src\nREASON: look\nACTION_END";

    private static ResponseParsingEngine engine() {
        TestServices services = TestServices.create();
        return new ResponseParsingEngine(services.commandNames(), services.services().safeguards(),
                                         ManualTicker.standing());
    }

    @Test
    void aRecoveredReplyThatCannotBeReadReportsTheReplyAsUnparseable() {
        try (MockedConstruction<ActionScreen> screens = mockConstruction(ActionScreen.class,
                (screen, context) -> when(screen.screened(any(), any()))
                        .thenThrow(new IllegalStateException("the screen broke")))) {
            ParsedResponse parsed = engine().parseResponse("", "look around");

            assertThat(parsed.isSuccessful()).isFalse();
            assertThat(parsed.getErrors()).contains("All parsing strategies failed")
                                          .noneMatch(error -> error.startsWith("Parsing failed unexpectedly"));
        }
    }

    @Test
    void onTheBreakerPathARecoveredReplyThatCannotBeReadLeavesTheBreakersAnswer() {
        try (MockedConstruction<ActionScreen> screens = mockConstruction(ActionScreen.class,
                (screen, context) -> when(screen.screened(any(), any()))
                        .thenThrow(new IllegalStateException("the screen broke")));
             MockedConstruction<JSONSchemaParser> parsers = mockConstruction(JSONSchemaParser.class,
                (parser, context) -> when(parser.parse(any(), any()))
                        .thenThrow(new IllegalArgumentException("the recovered reply is not JSON")))) {
            ResponseParsingEngine engine = engine();
            ParsedResponse        parsed = engine.parseResponse(BLOCK, "look around");
            for (int failure = 1; failure < 10 && !breakerOpen(parsed); failure++) {
                parsed = engine.parseResponse(BLOCK, "look around");
            }

            assertThat(parsed.getErrors())
                    .contains("Parsing service temporarily unavailable (circuit breaker open)");
        }
    }

    private static boolean breakerOpen(ParsedResponse parsed) {
        return parsed.getErrors().stream().anyMatch(error -> error.contains("circuit breaker open"));
    }
}
