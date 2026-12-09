package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.test.SandboxedShell;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The shell screen a JSON action is put to reads the security settings as they stand at each
 * reply, not as they stood when the parser was built.
 *
 * <p>The parser is built once, with the run's other parsers. Sandbox mode switched on during the
 * session has to refuse the next shell line a model proposes as JSON, as it refuses the same line
 * proposed any other way.</p>
 */
class TheJsonScreenFollowsTheSettingsAsTheyStandTest {

    private static final String REMOVE =
            "{\"action\": \"bash\", \"parameters\": {\"command\": \"rm notes.txt\"}}";

    @Test
    void sandboxModeSwitchedOnAfterTheParserWasBuiltRefusesTheNextShellLine() {
        TestServices     services = TestServices.create();
        JSONSchemaParser parser   = new JSONSchemaParser(services.services().safeguards().rules(),
                                                         ManualTicker.standing());
        ParsingContext   context  = new ParsingContext.Builder("tidy up").build();

        assertThat(validationOf(parser.parse(REMOVE, context)))
                .as("outside sandbox mode, rm is put to the person rather than refused here")
                .isNotEqualTo(ParsedAction.ValidationResult.SECURITY_RISK);

        try (SandboxedShell ignored =
                     SandboxedShell.allowing(services.settings().getSecurity(), "git")) {
            assertThat(validationOf(parser.parse(REMOVE, context)))
                    .isEqualTo(ParsedAction.ValidationResult.SECURITY_RISK);
        }
    }

    private static ParsedAction.ValidationResult validationOf(ParsedResponse parsed) {
        assertThat(parsed.getActions()).as("the reply was read as one action").hasSize(1);
        return parsed.getActions().get(0).getValidation();
    }
}
