package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.util.Ticker;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Parsing strategy that uses semantic analysis to infer commands from natural language.
 * This is used when structured formats fail and we need to extract intent from prose.
 */
public final class SemanticParser implements ParsingStrategy {

    /** Openings a model puts before what it means to do, removed before the intent is read. */
    private static final List<String> LEAD_INS = List.of(
        "I'll", "I will", "Let me", "I can", "I should", "I need to",
        "First,", "Next,", "Then,", "Now,", "To do this,");

    /** The commands that take one main parameter, and so are complete once it is present. */
    private static final List<String> ONE_PARAMETER_COMMANDS =
        List.of("read", "write", "edit", "analyze", "explain", "grep", "bash");

    /** What the time a parse took is measured on. */
    private final Ticker ticker;

    /** @param ticker what the time a parse took is measured on */
    public SemanticParser(Ticker ticker) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    @Override
    public ParsedResponse parse(String response, ParsingContext context) {
        long startTime = ticker.nanos();
        if (response == null || response.trim().isEmpty()) {
            return ParsedResponse.emptyResponse(ParsedResponse.ParsingStrategy.SEMANTIC_PARSING,
                                                response, ticker.since(startTime).toMillis());
        }
        ParsedAction action = extractSemanticAction(cleanResponse(response), context);
        if (action == null) {
            return new ParsedResponse.Builder(ParsedResponse.ParseResult.FORMAT_ERROR,
                                            ParsedResponse.ParsingStrategy.SEMANTIC_PARSING, response)
                .addError("Could not infer valid command from natural language")
                .addWarning("Try using more specific command words like 'read', 'write', 'search', etc.")
                .setProcessingTime(ticker.since(startTime).toMillis())
                .build();
        }
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.PARTIAL_SUCCESS,
                                        ParsedResponse.ParsingStrategy.SEMANTIC_PARSING, response)
            .addAction(action)
            .setConfidence(action.getConfidence())
            .addWarning("Command inferred from natural language - please verify parameters")
            .setProcessingTime(ticker.since(startTime).toMillis())
            .build();
    }

    /** The reply without its first lead-in and without trailing punctuation. */
    private static String cleanResponse(String response) {
        String cleaned = response.trim();
        for (String prefix : LEAD_INS) {
            if (cleaned.startsWith(prefix)) {
                cleaned = cleaned.substring(prefix.length()).trim();
                break;
            }
        }
        return cleaned.replaceAll("[.!?]+$", "").trim();
    }

    /** The action a sentence asks for, the sentence itself kept as its rationale. */
    private ParsedAction extractSemanticAction(String response, ParsingContext context) {
        String lowerResponse = response.toLowerCase();
        String command = inferCommand(lowerResponse, context);
        if (command == null) {
            return null;
        }
        Map<String, Object> parameters = SemanticParameters.forCommand(response, command);
        ParsedAction.ValidationResult validation =
                ActionValidation.ofInferredAction(command, parameters, context);
        String message = validation == ParsedAction.ValidationResult.REQUIRES_INFERENCE
                ? "Command '" + command + "' requires parameter inference from context"
                : ActionValidation.messageFor(validation, command);

        return new ParsedAction.Builder(command)
            .setParameters(parameters)
            .setReasoning(response)
            .setConfidence(calculateSemanticConfidence(lowerResponse, command, parameters, context))
            .setValidation(validation, message)
            .addMetadata("parser", "semantic")
            .addMetadata("intent_strength", IntentLexicon.strengthOf(lowerResponse, command))
            .addMetadata("parameter_completeness", calculateParameterCompleteness(parameters, command))
            .build();
    }

    /**
     * The command a sentence signals most strongly, or the one the context suggests when it signals
     * none. A sentence saying the model cannot act yields no command at all.
     */
    private static String inferCommand(String lowerResponse, ParsingContext context) {
        if (NonActionableReplies.isNonActionable(lowerResponse)) {
            return null;
        }
        return IntentLexicon.strongestIntentIn(lowerResponse)
            .orElseGet(context::suggestCommand);
    }

    private static double calculateSemanticConfidence(String response, String command,
                                                      Map<String, Object> parameters,
                                                      ParsingContext context) {
        double confidence = 0.0;
        confidence += IntentLexicon.strengthOf(response, command) * 0.5;
        confidence += calculateParameterCompleteness(parameters, command) * 0.3;
        if (context.wasCommandRecentlyUsed(command)) {
            confidence += 0.1;
        }
        // Penalty for missing critical parameters
        if (FilePathRule.requiresPath(command) && !FilePathRule.isSatisfiedBy(parameters)) {
            confidence *= 0.5;
        }
        return Math.max(0.1, Math.min(0.7, confidence)); // Cap at 0.7 for semantic parsing
    }

    /** How much of what the command needs is present: its path, its pattern or its line. */
    private static double calculateParameterCompleteness(Map<String, Object> parameters, String command) {
        if (!ONE_PARAMETER_COMMANDS.contains(command)) {
            return 1.0;
        }
        int present = 0;
        if (FilePathRule.isSatisfiedBy(parameters)) {
            present++;
        }
        if (parameters.containsKey("pattern")) {
            present++;
        }
        if (parameters.containsKey("command")) {
            present++;
        }
        return present;
    }

    @Override
    public String getStrategyName() {
        return "Semantic Parser";
    }
    
    @Override
    public int getPriority() {
        return 4; // Fifth priority - used when structured formats fail
    }
    
    @Override
    public boolean canHandle(String response) {
        // Can always attempt semantic parsing, but with lower confidence
        return response != null && !response.trim().isEmpty();
    }
    
    @Override
    public double getExpectedConfidence() {
        return 0.4; // Lower confidence for semantic inference
    }
    
    @Override
    public boolean isFallbackStrategy() {
        return true;
    }
    
    @Override
    public String getParsingErrorDetails(String response) {
        return "Semantic parsing failed - could not infer clear command intent from: " + 
               (response.length() > 100 ? response.substring(0, 100) + "..." : response);
    }
    
    @Override
    public String[] getExampleFormats() {
        return new String[] {
            "Please read the main Java file",
            "I need to search for class definitions in the source code",
            "Can you list the files in the current directory?",
            "Show me the contents of config.json",
            "Find all occurrences of 'TODO' in the project"
        };
    }
}