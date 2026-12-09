package com.eonmux.cadetcoder.ai.parsing;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * Represents a parsed AI response with validation results, confidence scores, and extracted actions.
 * This class encapsulates the results of the multi-tier parsing process.
 */
public final class ParsedResponse {
    
    public enum ParseResult {
        SUCCESS,           // Successfully parsed with high confidence
        PARTIAL_SUCCESS,   // Parsed but with low confidence or missing elements
        FORMAT_ERROR,      // Unable to parse due to format issues
        VALIDATION_ERROR,  // Parsed but failed validation
        EMPTY_RESPONSE,    // No actionable content found
        SECURITY_ERROR     // Response contains security concerns
    }
    
    /**
     * Which parser read the reply, in the order they are tried.
     *
     * <p>The order is the engine's tolerance, not advice to the model: the system prompts ask for
     * an {@code ACTION_START}/{@code ACTION_END} block and for nothing else, and every other member
     * here exists to salvage a reply that did not follow them.</p>
     */
    public enum ParsingStrategy {
        ACTION_BLOCK,      // The ACTION_START/END block the system prompts require
        JSON_SCHEMA,       // A JSON object, which no prompt asks for
        TOOL_CALL,         // A tool call in the notation the model's own vendor trained it on
        XML_ACTION,        // XML action tag format
        SEMANTIC_PARSING,  // Natural language inference
        FUZZY_PARSING      // Last resort pattern matching
    }
    
    private final ParseResult result;
    private final ParsingStrategy strategyUsed;
    private final List<ParsedAction> actions;
    private final double confidence;
    private final List<String> errors;
    private final List<String> warnings;
    private final Map<String, Object> metadata;
    private final String originalResponse;
    private final long processingTimeMs;
    
    private ParsedResponse(Builder builder) {
        this.result           = builder.result;
        this.strategyUsed     = builder.strategyUsed;
        this.actions          = new ArrayList<>(builder.actions);
        this.confidence       = builder.confidence;
        this.originalResponse = builder.originalResponse;
        this.processingTimeMs = builder.processingTimeMs;
        this.errors           = new ArrayList<>(builder.errors);
        this.warnings         = new ArrayList<>(builder.warnings);
        this.metadata         = new HashMap<>(builder.metadata);
    }

    /**
     * What every strategy reports for a reply with nothing in it.
     *
     * @param strategy         the strategy that was asked
     * @param response         the reply, null or blank
     * @param processingTimeMs how long the strategy took to find it empty
     * @return an {@link ParseResult#EMPTY_RESPONSE} result
     */
    static ParsedResponse emptyResponse(ParsingStrategy strategy, String response,
                                        long processingTimeMs) {
        return new Builder(ParseResult.EMPTY_RESPONSE, strategy, response)
            .addError("Empty or null response")
            .setProcessingTime(processingTimeMs)
            .build();
    }

    /**
     * Collects a parse's outcome step by step. Not thread-safe; each parse builds its own.
     */
    public static class Builder {
        private final ParseResult         result;
        private final ParsingStrategy     strategyUsed;
        private final List<ParsedAction>  actions  = new ArrayList<>();
        private       double              confidence;
        private final List<String>        errors   = new ArrayList<>();
        private final List<String>        warnings = new ArrayList<>();
        private final Map<String, Object> metadata = new HashMap<>();
        private final String              originalResponse;
        private       long                processingTimeMs;

        public Builder(ParseResult result, ParsingStrategy strategyUsed, String originalResponse) {
            this.result = result;
            this.strategyUsed = strategyUsed;
            this.originalResponse = originalResponse;
        }

        public Builder addAction(ParsedAction action) {
            this.actions.add(action);
            return this;
        }

        /**
         * Adds every action, in order.
         *
         * @param parsed the actions the parse produced
         * @return this builder
         */
        public Builder addActions(List<ParsedAction> parsed) {
            this.actions.addAll(parsed);
            return this;
        }

        public Builder setConfidence(double confidence) {
            this.confidence = confidence;
            return this;
        }

        public Builder addError(String error) {
            this.errors.add(error);
            return this;
        }

        public Builder addWarning(String warning) {
            this.warnings.add(warning);
            return this;
        }

        public Builder addMetadata(String key, Object value) {
            this.metadata.put(key, value);
            return this;
        }

        public Builder setProcessingTime(long timeMs) {
            this.processingTimeMs = timeMs;
            return this;
        }

        public ParsedResponse build() {
            return new ParsedResponse(this);
        }
    }

    // Getters
    public ParseResult getResult() {
        return result;
    }
    
    public ParsingStrategy getStrategyUsed() {
        return strategyUsed;
    }
    
    public List<ParsedAction> getActions() {
        return new ArrayList<>(actions);
    }
    
    public double getConfidence() {
        return confidence;
    }
    
    public List<String> getErrors() {
        return new ArrayList<>(errors);
    }
    
    public List<String> getWarnings() {
        return new ArrayList<>(warnings);
    }
    
    public Map<String, Object> getMetadata() {
        return new HashMap<>(metadata);
    }
    
    public String getOriginalResponse() {
        return originalResponse;
    }
    
    public long getProcessingTimeMs() {
        return processingTimeMs;
    }
    
    // Utility methods
    public boolean isSuccessful() {
        return result == ParseResult.SUCCESS || result == ParseResult.PARTIAL_SUCCESS;
    }
    
    public boolean hasErrors() {
        return !errors.isEmpty();
    }
    
    public boolean hasWarnings() {
        return !warnings.isEmpty();
    }
    
    public boolean hasActions() {
        return !actions.isEmpty();
    }
    
    public ParsedAction getFirstAction() {
        return actions.isEmpty() ? null : actions.get(0);
    }
    
    public boolean isHighConfidence() {
        return confidence >= 0.8;
    }
    
    public boolean isMediumConfidence() {
        return confidence >= 0.5 && confidence < 0.8;
    }
    
    public boolean isLowConfidence() {
        return confidence < 0.5;
    }
    
    /**
     * Returns a detailed diagnostic string for debugging parsing issues
     */
    public String getDiagnosticInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("ParsedResponse Diagnostics:\n");
        sb.append("  Result: ").append(result).append("\n");
        sb.append("  Strategy: ").append(strategyUsed).append("\n");
        sb.append("  Confidence: ").append(String.format("%.2f", confidence)).append("\n");
        sb.append("  Actions found: ").append(actions.size()).append("\n");
        sb.append("  Processing time: ").append(processingTimeMs).append("ms\n");
        appendListing(sb, "Errors", errors);
        appendListing(sb, "Warnings", warnings);
        if (!metadata.isEmpty()) {
            sb.append("  Metadata:\n");
            for (Map.Entry<String, Object> entry : metadata.entrySet()) {
                sb.append("    ").append(entry.getKey()).append(": ").append(entry.getValue()).append("\n");
            }
        }
        return sb.toString();
    }

    private static void appendListing(StringBuilder sb, String heading, List<String> entries) {
        if (entries.isEmpty()) {
            return;
        }
        sb.append("  ").append(heading).append(":\n");
        for (String entry : entries) {
            sb.append("    - ").append(entry).append("\n");
        }
    }

    @Override
    public String toString() {
        return String.format("ParsedResponse{result=%s, strategy=%s, actions=%d, confidence=%.2f}", 
                           result, strategyUsed, actions.size(), confidence);
    }
}