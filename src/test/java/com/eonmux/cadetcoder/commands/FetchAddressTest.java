package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Where a {@code webfetch} goes, as given, as typed, or as chosen in place of a placeholder. */
class FetchAddressTest {

    private TestOutputCapture output;
    private FetchAddress      address;

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
        address = new FetchAddress(new LoggingCommandSupport() { });
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    @Test
    void onlyAplainYesIsAyes() {
        assertThat(FetchAddress.saidYes("Y")).isTrue();
        assertThat(FetchAddress.saidYes(" yes ")).isTrue();
        assertThat(FetchAddress.saidYes("yes please")).isTrue();
        assertThat(FetchAddress.saidYes("yesterday")).isFalse();
        assertThat(FetchAddress.saidYes("no")).isFalse();
        assertThat(FetchAddress.saidYes(null)).isFalse();
    }

    @Test
    void aGivenUrlThatIsUsableIsKept() {
        FetchAddress.Checked checked = address.given("https://www.wikipedia.org/wiki/Java", new HashMap<>());

        assertThat(checked.refusal()).isNull();
        assertThat(checked.url()).isEqualTo("https://www.wikipedia.org/wiki/Java");
    }

    @Test
    void aGivenPlaceholderIsRefused() {
        FetchAddress.Checked checked = address.given("https://placeholder.com/page", new HashMap<>());

        assertThat(checked.url()).isNull();
        assertThat(checked.refusal().isError()).isTrue();
        assertThat(checked.refusal().getOutput())
                .isEqualTo("Error: placeholder URL provided: https://placeholder.com/page");
    }

    @Test
    void nothingTypedCancels() {
        IterativeCommand.StepResult result = address.fromReply(new HashMap<>(), "  ");

        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).isEqualTo("No URL provided, cancelled");
    }

    @Test
    void aTypedUrlIsSettledWithTheDefaultsAndThePromptIsAskedFor() {
        Map<String, Object> context = new HashMap<>();

        IterativeCommand.StepResult result = address.fromReply(context, " https://www.wikipedia.org/wiki/Java ");

        assertThat(result.isComplete()).isFalse();
        assertThat(result.getNextPrompt()).isEqualTo(FetchAddress.ASK_FOR_PROMPT);
        assertThat(context).containsEntry("url", "https://www.wikipedia.org/wiki/Java")
                           .containsEntry("forceFlag", false)
                           .containsEntry("timeoutSec", WebFetchOptions.DEFAULT_TIMEOUT)
                           .containsEntry("step", "get_prompt");
    }

    @Test
    void aTypedPlaceholderIsOfferedAsubstitute() {
        Map<String, Object> context = new HashMap<>();

        IterativeCommand.StepResult result = address.fromReply(context, "https://placeholder.com/page");

        assertThat(context).containsEntry("step", "confirm_placeholder_substitution")
                           .containsEntry("originalUrl", "https://placeholder.com/page")
                           .containsKey("suggestedUrl");
        assertThat(result.getNextPrompt()).endsWith("? (yes/no)");
    }

    @Test
    void declinedSubstitutionWithNoOriginalAsksForTheUrlAgain() {
        Map<String, Object> context = new HashMap<>();

        IterativeCommand.StepResult result = address.fromSubstitution(context, "no");

        assertThat(context).containsEntry("step", "get_url");
        assertThat(result.getOutput()).isEqualTo("No URL available");
    }
}
