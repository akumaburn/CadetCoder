package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.TokenUsage;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a provider reports must reach the figures the user is shown.
 *
 * <p>The session line is the assertion because it is the user-visible symptom: it leads every count
 * with {@code ~} to mark it approximate, and that mark was unconditional — the tool said "estimated"
 * even where the provider had sent exact numbers, because nothing read them.</p>
 */
class ProviderUsageReachesMetricsTest {

    @BeforeEach
    void setUp() {
        System.setProperty(CompletionService.RETRY_BACKOFF_PROPERTY, "0");
        ReportedUsage.clear();
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(CompletionService.RETRY_BACKOFF_PROPERTY);
        ReportedUsage.clear();
    }

    /**
     * Runs one completion whose client publishes {@code usage}, and returns the session line.
     *
     * @param usage what the "provider" reported, or {@code null} to report nothing
     */
    private String summaryAfterOneCompletion(TokenUsage usage) {
        // The backend publishes usage as a side effect of parsing the response, exactly as the
        // real ones do, and on the same thread.
        TestServices services = TestServices.answeredBy(StubbedProvider.answeringWith(asked -> {
            ReportedUsage.report(usage);
            return "an answer";
        }));

        AiConfig aiConfig = services.settings().getAi();
        aiConfig.setApiEndpoint("http://localhost:8012");
        aiConfig.setModel("test-model");

        services.completions().complete(new PromptData("system", "user"), new HashMap<>());

        return services.completions().metrics().sessionSummary();
    }

    @Test
    @DisplayName("Provider-reported counts are used verbatim and are not marked as estimates")
    void reportedUsageIsUsedAndNotMarkedApproximate() {
        String summary = summaryAfterOneCompletion(new TokenUsage(800, 200, 55));

        assertThat(summary).contains("1,000 in");
        assertThat(summary).contains("55 out");
        assertThat(summary).contains("80% cached");
        // The distinguishing assertion: no "~" anywhere, because nothing here was guessed.
        assertThat(summary).doesNotContain("~");
    }

    @Test
    @DisplayName("A provider that reports nothing still yields an estimate, marked as one")
    void absentUsageFallsBackToAMarkedEstimate() {
        String summary = summaryAfterOneCompletion(null);

        assertThat(summary).contains("~");
        assertThat(summary).contains("1 request");
    }
}
