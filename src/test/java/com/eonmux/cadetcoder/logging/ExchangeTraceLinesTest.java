package com.eonmux.cadetcoder.logging;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The debug log's account of an exchange says what was sent and received, and never a credential
 * header's value.
 */
public class ExchangeTraceLinesTest {

    private static Map<String, String> headers(String... namesAndValues) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (int at = 0; at < namesAndValues.length; at += 2) {
            headers.put(namesAndValues[at], namesAndValues[at + 1]);
        }
        return headers;
    }

    @Test
    public void aRequestHeaderNamedForAKeyIsMasked() {
        List<String> lines = ExchangeTraceLines.httpRequest("POST", "https://example.test/v1",
                headers("X-Api-Key", "0123456789"), null);

        assertThat(lines).contains("X-Api-Key: [MASKED]").noneMatch(line -> line.contains("0123456789"));
    }

    @Test
    public void aRequestCookieIsMaskedThoughItsNameSaysNothingOfAKey() {
        List<String> lines = ExchangeTraceLines.httpRequest("GET", "https://example.test/",
                headers("Cookie", "session=abcdefghijklmnop"), null);

        assertThat(lines).noneMatch(line -> line.contains("abcdefghijklmnop"));
    }

    @Test
    public void aResponseCookieIsMasked() {
        List<String> lines = ExchangeTraceLines.httpResponse(401, null,
                headers("Set-Cookie", "session=abcdefghijklmnop; Path=/"));

        assertThat(lines).noneMatch(line -> line.contains("abcdefghijklmnop"));
    }

    @Test
    public void anOrdinaryResponseHeaderIsKept() {
        List<String> lines = ExchangeTraceLines.httpResponse(200, null,
                headers("Content-Type", "application/json"));

        assertThat(lines).containsExactly("HTTP Response: 200",
                                          "--- RESPONSE HEADERS START ---",
                                          "Content-Type: application/json",
                                          "--- RESPONSE HEADERS END ---");
    }

    @Test
    public void aRequestBodyIsFramedAndAnEmptyOneLeftOut() {
        assertThat(ExchangeTraceLines.httpRequest("POST", "u", null, "{}"))
                .containsExactly("HTTP POST u", "--- REQUEST BODY START ---", "{}",
                                 "--- REQUEST BODY END ---");
        assertThat(ExchangeTraceLines.httpRequest("POST", "u", null, "")).containsExactly("HTTP POST u");
    }

    @Test
    public void aRequestTraceWithoutABodySaysWhatThePromptWas() {
        List<String> lines = ExchangeTraceLines.aiRequestTrace(null, "m", 0.5, null);

        assertThat(lines).hasSize(4);
        assertThat(lines.get(0)).startsWith("FULL REQUEST to m (temp: ");
        assertThat(lines.subList(1, 4)).containsExactly("--- PROMPT START ---", "<null>", "--- PROMPT END ---");
    }

    @Test
    public void aResponseSummaryNamesTheShapesItContains() {
        List<String> lines = ExchangeTraceLines.aiResponseSummary("<think>x</think>\nACTION_START\n```", 1000);

        assertThat(lines).contains("RESPONSE_PATTERN: Contains <think> blocks",
                                   "RESPONSE_PATTERN: Contains ACTION blocks",
                                   "RESPONSE_PATTERN: Contains code blocks");
    }

    @Test
    public void anAbsentResponseIsSummarisedWithoutPatterns() {
        List<String> lines = ExchangeTraceLines.aiResponseSummary(null, 0);

        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).isEqualTo("RESPONSE (duration: 0ms): null");
        assertThat(lines.get(1)).startsWith("RESPONSE_STATS: length=0 chars, lines=0, rate=");
    }

    @Test
    public void aResponseTraceShowsTheBodyBeforeTheParsedContent() {
        assertThat(ExchangeTraceLines.aiResponseTrace("parsed", 7, "raw"))
                .containsExactly("FULL RESPONSE (duration: 7ms)", "--- FULL RESPONSE BODY START ---",
                                 "raw", "--- FULL RESPONSE BODY END ---", "--- PARSED CONTENT START ---",
                                 "parsed", "--- PARSED CONTENT END ---");
    }
}
