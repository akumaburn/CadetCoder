package com.eonmux.cadetcoder.ai.parsing;

import java.util.List;
import java.util.Map;

/**
 * The FORMAT errors the engine reports for a reply it could not read, with what each strategy
 * expected and what the reply should have looked like.
 */
final class UnparseableReply {

    /** What the reply should look like, by what the request asks for. */
    private static final Map<String, String> FORMAT_SUGGESTIONS = Map.of(
        "read", "Try: {\"action\": \"read\", \"parameters\": {\"file_path\": \"your/file/path\"}, \"reasoning\": \"Read the file\", \"confidence\": 0.9}",
        "write", "Try: {\"action\": \"write\", \"parameters\": {\"file_path\": \"output.txt\", \"content\": \"Hello World\"}, \"reasoning\": \"Create file\", \"confidence\": 0.9}",
        "search", "Try: {\"action\": \"grep\", \"parameters\": {\"pattern\": \"search_term\", \"path\": \"src/\"}, \"reasoning\": \"Search for pattern\", \"confidence\": 0.9}");

    private static final String DEFAULT_FORMAT_SUGGESTION =
        "Use JSON format: {\"action\": \"command\", \"parameters\": {...}, \"reasoning\": \"explanation\", \"confidence\": 0.9}";

    private UnparseableReply() {}

    /**
     * The report for a reply no strategy and no recovery could read.
     *
     * @param aiResponse the reply
     * @param context    what the engine knows about this turn
     * @param startTime  when the parse began, in epoch milliseconds
     * @param strategies every strategy, each of which that could have read the reply says what it
     *                   expected
     * @return a FORMAT error
     */
    static ParsedResponse report(String aiResponse, ParsingContext context, long startTime,
                                 List<ParsingStrategy> strategies) {
        ParsedResponse.Builder failureBuilder = new ParsedResponse.Builder(
            ParsedResponse.ParseResult.FORMAT_ERROR,
            ParsedResponse.ParsingStrategy.JSON_SCHEMA, // Default strategy for error reporting
            aiResponse)
            .addError("All parsing strategies failed")
            .addError("Unable to extract actionable content from AI response")
            .setProcessingTime(System.currentTimeMillis() - startTime);
        for (ParsingStrategy strategy : strategies) {
            if (strategy.canHandle(aiResponse)) {
                failureBuilder.addError(strategy.getStrategyName() + ": "
                                        + strategy.getParsingErrorDetails(aiResponse));
            }
        }
        return failureBuilder
            .addWarning("Suggestion: " + FORMAT_SUGGESTIONS.getOrDefault(context.inferIntent(),
                                                                        DEFAULT_FORMAT_SUGGESTION))
            .build();
    }

    /**
     * The report for a parse that failed unexpectedly. Reports a FORMAT error (the turn can be
     * retried with a format correction) and surfaces the underlying exception so the cause is
     * visible in logs and diagnostics rather than being swallowed.
     *
     * @param aiResponse the reply
     * @param startTime  when the parse began, in epoch milliseconds
     * @param cause      the failure
     * @return a FORMAT error naming the failure
     */
    static ParsedResponse failedUnexpectedly(String aiResponse, long startTime, Throwable cause) {
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.FORMAT_ERROR,
                                        ParsedResponse.ParsingStrategy.JSON_SCHEMA, aiResponse)
            .addError("Parsing failed unexpectedly: " + cause.getClass().getSimpleName()
                      + (cause.getMessage() != null ? ": " + cause.getMessage() : ""))
            .addError("Unable to extract actionable content from AI response")
            .setProcessingTime(System.currentTimeMillis() - startTime)
            .build();
    }
}
