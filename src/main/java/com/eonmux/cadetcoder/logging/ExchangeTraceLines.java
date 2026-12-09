package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.security.SecretRedactor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The debug log's account of one exchange with a model or an HTTP endpoint, as the lines it is
 * written in.
 *
 * <p>Composed here and logged by {@link DebugLogger}, one line at a time, so that each line keeps
 * its own timestamp and passes through the masking every debug line passes through. Header values
 * are masked here as well, by name, because a credential header is a credential whatever its value
 * looks like.</p>
 *
 * <p>Stateless.</p>
 */
final class ExchangeTraceLines {

    /** How much of a prompt or a response the summary line shows. */
    private static final int SUMMARY_CHARS = 500;

    private ExchangeTraceLines() {
    }

    /**
     * The summary of a prompt sent to a model.
     *
     * @param prompt      the prompt; may be {@code null}
     * @param model       the model asked
     * @param temperature the temperature it was asked at
     * @return the lines, in order
     */
    static List<String> aiRequestSummary(String prompt, String model, double temperature) {
        int promptLength = prompt != null ? prompt.length() : 0;
        int promptLines  = prompt != null ? prompt.split("\n").length : 0;
        return List.of(
                String.format("REQUEST to %s (temp: %.2f): %s", model, temperature,
                              truncate(prompt, SUMMARY_CHARS)),
                String.format("REQUEST_STATS: length=%d chars, lines=%d, model=%s",
                              promptLength, promptLines, model));
    }

    /**
     * The whole of a request sent to a model, without truncation.
     *
     * @param prompt          the prompt; may be {@code null}
     * @param model           the model asked
     * @param temperature     the temperature it was asked at
     * @param fullRequestBody the request body as sent; may be {@code null}
     * @return the lines, in order
     */
    static List<String> aiRequestTrace(String prompt, String model, double temperature,
                                       String fullRequestBody) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format("FULL REQUEST to %s (temp: %.2f)", model, temperature));
        lines.add("--- PROMPT START ---");
        lines.add(prompt != null ? prompt : "<null>");
        lines.add("--- PROMPT END ---");
        if (fullRequestBody != null) {
            lines.add("--- FULL REQUEST BODY START ---");
            lines.add(fullRequestBody);
            lines.add("--- FULL REQUEST BODY END ---");
        }
        return lines;
    }

    /**
     * The summary of a model's response, with the shapes in it worth knowing about.
     *
     * @param response the response; may be {@code null}
     * @param duration how long it took, in milliseconds
     * @return the lines, in order
     */
    static List<String> aiResponseSummary(String response, long duration) {
        int totalLength = response != null ? response.length() : 0;
        int lineCount   = response != null ? response.split("\n").length : 0;

        List<String> lines = new ArrayList<>();
        lines.add(String.format("RESPONSE (duration: %dms): %s", duration,
                                truncate(response, SUMMARY_CHARS)));
        lines.add(String.format("RESPONSE_STATS: length=%d chars, lines=%d, rate=%.1f chars/sec",
                                totalLength, lineCount,
                                totalLength / Math.max(duration / 1000.0, 0.001)));
        if (response != null) {
            lines.addAll(patternsIn(response));
        }
        return lines;
    }

    private static List<String> patternsIn(String response) {
        List<String> lines = new ArrayList<>();
        if (response.contains("<think>")) {
            lines.add("RESPONSE_PATTERN: Contains <think> blocks");
        }
        if (response.contains("ACTION_START")) {
            lines.add("RESPONSE_PATTERN: Contains ACTION blocks");
        }
        if (response.contains("```")) {
            lines.add("RESPONSE_PATTERN: Contains code blocks");
        }
        return lines;
    }

    /**
     * The whole of a model's response, without truncation.
     *
     * @param response         the parsed content; may be {@code null}
     * @param duration         how long it took, in milliseconds
     * @param fullResponseBody the response body as it arrived; may be {@code null}
     * @return the lines, in order
     */
    static List<String> aiResponseTrace(String response, long duration, String fullResponseBody) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format("FULL RESPONSE (duration: %dms)", duration));
        if (fullResponseBody != null) {
            lines.add("--- FULL RESPONSE BODY START ---");
            lines.add(fullResponseBody);
            lines.add("--- FULL RESPONSE BODY END ---");
        }
        lines.add("--- PARSED CONTENT START ---");
        lines.add(response != null ? response : "<null>");
        lines.add("--- PARSED CONTENT END ---");
        return lines;
    }

    /**
     * An HTTP request, with any header whose name marks it as a credential masked.
     *
     * @param method  the HTTP method
     * @param url     where it was sent
     * @param headers its headers; may be {@code null}
     * @param body    its body; may be {@code null}
     * @return the lines, in order
     */
    static List<String> httpRequest(String method, String url, Map<String, String> headers, String body) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format("HTTP %s %s", method, url));
        if (headers != null && !headers.isEmpty()) {
            lines.add("--- HEADERS START ---");
            headers.forEach((key, value) -> lines.add(key + ": " + requestHeaderValue(key, value)));
            lines.add("--- HEADERS END ---");
        }
        addBody(lines, body, "REQUEST BODY");
        return lines;
    }

    /**
     * @return {@code [MASKED]} for a header whose name speaks of authorisation or a key, the
     *         credential marker for any other credential header, and the value otherwise
     */
    private static String requestHeaderValue(String key, String value) {
        String name = key.toLowerCase(Locale.getDefault());
        if (name.contains("auth") || name.contains("key")) {
            return "[MASKED]";
        }
        return SecretRedactor.redactHeader(key, value);
    }

    /**
     * An HTTP response, with credential headers masked.
     *
     * @param statusCode the HTTP status
     * @param body       its body; may be {@code null}
     * @param headers    its headers; may be {@code null}
     * @return the lines, in order
     */
    static List<String> httpResponse(int statusCode, String body, Map<String, String> headers) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format("HTTP Response: %d", statusCode));
        if (headers != null && !headers.isEmpty()) {
            lines.add("--- RESPONSE HEADERS START ---");
            headers.forEach((key, value) -> lines.add(key + ": " + SecretRedactor.redactHeader(key, value)));
            lines.add("--- RESPONSE HEADERS END ---");
        }
        addBody(lines, body, "RESPONSE BODY");
        return lines;
    }

    private static void addBody(List<String> lines, String body, String name) {
        if (body != null && !body.isEmpty()) {
            lines.add("--- " + name + " START ---");
            lines.add(body);
            lines.add("--- " + name + " END ---");
        }
    }

    /**
     * Shortens text for a summary line.
     *
     * @param str       the text; may be {@code null}
     * @param maxLength how many characters are kept
     * @return the text, its first {@code maxLength} characters marked as truncated, or
     *         {@code "null"}
     */
    static String truncate(String str, int maxLength) {
        if (str == null) {
            return "null";
        }
        if (str.length() <= maxLength) {
            return str;
        }
        return str.substring(0, maxLength) + "... (truncated)";
    }
}
