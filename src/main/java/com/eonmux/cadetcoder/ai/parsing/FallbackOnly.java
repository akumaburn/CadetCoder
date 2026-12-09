package com.eonmux.cadetcoder.ai.parsing;

/**
 * Re-labels a result that only a guess produced, so that no caller runs it.
 *
 * <p>The result becomes a {@link ParsedResponse.ParseResult#FORMAT_ERROR} carrying
 * {@link ResponseParsingEngine#FALLBACK_ONLY_METADATA}. Actions, confidence, warnings and metadata
 * are kept so callers can still report what was guessed and why the turn needs a format
 * correction.</p>
 */
final class FallbackOnly {

    private FallbackOnly() {}

    /**
     * A result only a natural-language fallback matched.
     *
     * @param result the result
     * @return the re-labelled result
     */
    static ParsedResponse marked(ParsedResponse result) {
        return marked(result,
            "Only the " + result.getStrategyUsed() + " fallback matched, which infers actions from prose");
    }

    /**
     * A result that is only a guess, for the reason given.
     *
     * @param result the result
     * @param reason why it is only a guess
     * @return the re-labelled result
     */
    static ParsedResponse marked(ParsedResponse result, String reason) {
        ParsedResponse.Builder builder = new ParsedResponse.Builder(
            ParsedResponse.ParseResult.FORMAT_ERROR, result.getStrategyUsed(), result.getOriginalResponse())
            .addActions(result.getActions());
        result.getErrors().forEach(builder::addError);
        result.getWarnings().forEach(builder::addWarning);
        result.getMetadata().forEach(builder::addMetadata);
        return builder
            .addError("No structured action format (JSON / ACTION block / XML) found in the response")
            .addError(reason)
            .addMetadata(ResponseParsingEngine.FALLBACK_ONLY_METADATA, true)
            .setProcessingTime(result.getProcessingTimeMs())
            .setConfidence(result.getConfidence())
            .build();
    }
}
