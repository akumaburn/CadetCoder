package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.util.Ticker;


import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Last resort parsing strategy that uses fuzzy pattern matching and heuristics.
 * This parser attempts to extract any actionable content from malformed or unclear responses.
 */
public final class FuzzyParser implements ParsingStrategy {

    /** Common misspellings of a command, to the command meant. */
    private static final Map<String, String> COMMAND_CORRECTIONS = Map.ofEntries(
        Map.entry("raed", "read"), Map.entry("reda", "read"), Map.entry("readd", "read"),
        Map.entry("wriet", "write"), Map.entry("wrtie", "write"), Map.entry("wirte", "write"),
        Map.entry("edti", "edit"), Map.entry("eidt", "edit"), Map.entry("editr", "edit"),
        Map.entry("serach", "grep"), Map.entry("saerch", "grep"), Map.entry("finde", "grep"),
        Map.entry("liste", "ls"), Map.entry("lsit", "ls"),
        Map.entry("hsab", "bash"), Map.entry("shel", "bash"), Map.entry("runn", "bash"),
        Map.entry("exec", "bash"),
        Map.entry("analize", "analyze"), Map.entry("analayze", "analyze"),
        Map.entry("explian", "explain"), Map.entry("expalin", "explain"));

    // Patterns for finding anything that looks like a command
    private static final Pattern COMMAND_LIKE_PATTERN = Pattern.compile(
        "\\b(read|write|edit|grep|search|bash|execute|analyze|explain|ls|list|find|show|view|create|modify|run|cat|echo|pwd|mkdir|touch)\\b",
        Pattern.CASE_INSENSITIVE
    );

    /** Filler that does not help say what is meant, removed before the reply is read. */
    private static final List<String> FILLER_WORDS = List.of(
        "I think", "I believe", "maybe", "perhaps", "probably", "likely",
        "I would", "I could", "I should", "let me", "how about");

    /** What a reply that names a file asks to do with it, in order of precedence. */
    private static final CueTable FILE_INTENTS = CueTable.of(List.of(
        Map.entry("read", List.of("content", "show", "display", "see")),
        Map.entry("edit", List.of("change", "modify", "update", "fix")),
        Map.entry("write", List.of("create", "make", "generate"))));

    /** What any reply asks to do, in order of precedence, when no file intent applies. */
    private static final CueTable GENERAL_INTENTS = CueTable.of(List.of(
        Map.entry("grep", List.of("find", "search", "look for", "locate")),
        Map.entry("bash", List.of("run", "execute", "command", "shell")),
        Map.entry("analyze", List.of("analyze", "review", "examine", "check")),
        Map.entry("ls", List.of("list", "files", "directory", "contents"))));

    /** Extensions whose mention marks a reply as being about a file. */
    private static final List<String> FILE_EXTENSIONS =
        List.of(".java", ".js", ".py", ".txt", ".json", ".xml");

    /** What the time a parse took is measured on. */
    private final Ticker ticker;

    /** @param ticker what the time a parse took is measured on */
    public FuzzyParser(Ticker ticker) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    @Override
    public ParsedResponse parse(String response, ParsingContext context) {
        long startTime = ticker.nanos();
        if (response == null || response.trim().isEmpty()) {
            return ParsedResponse.emptyResponse(ParsedResponse.ParsingStrategy.FUZZY_PARSING, response,
                                                ticker.since(startTime).toMillis());
        }
        ParsedAction action = bestGuess(cleanAndNormalizeResponse(response), context);
        if (action == null) {
            return new ParsedResponse.Builder(ParsedResponse.ParseResult.FORMAT_ERROR,
                                            ParsedResponse.ParsingStrategy.FUZZY_PARSING, response)
                .addError("Unable to extract any actionable content")
                .addError("Response appears to be non-actionable text")
                .addWarning("Consider providing more explicit command instructions")
                .setProcessingTime(ticker.since(startTime).toMillis())
                .build();
        }
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.PARTIAL_SUCCESS,
                                        ParsedResponse.ParsingStrategy.FUZZY_PARSING, response)
            .addAction(action)
            .setConfidence(action.getConfidence())
            .addWarning("Action extracted using fuzzy parsing - please verify before execution")
            .addWarning("Consider using more structured command format for better accuracy")
            .setProcessingTime(ticker.since(startTime).toMillis())
            .build();
    }

    /**
     * The most credible action a reply yields: a command it names, then one a misspelling stands
     * for, then one its wording implies, and last a guess from the context.
     */
    private ParsedAction bestGuess(String response, ParsingContext context) {
        ParsedAction action = namedCommandAction(response, context);
        if (action == null) {
            action = correctedTypoAction(response, context);
        }
        if (action == null) {
            action = attemptPatternInference(response, context);
        }
        if (action == null) {
            action = generateContextualGuess(response, context);
        }
        return action;
    }

    private static String cleanAndNormalizeResponse(String response) {
        String cleaned = response.trim().replaceAll("\\s+", " ");
        for (String filler : FILLER_WORDS) {
            cleaned = cleaned.replaceAll("(?i)\\b" + Pattern.quote(filler) + "\\b", " ");
        }
        return cleaned.trim();
    }

    /** The first command-like word the reply uses, every one it uses recorded beside it. */
    private ParsedAction namedCommandAction(String response, ParsingContext context) {
        Matcher commandMatcher = COMMAND_LIKE_PATTERN.matcher(response.toLowerCase());
        List<String> foundCommands = new ArrayList<>();
        while (commandMatcher.find()) {
            String command = commandMatcher.group().toLowerCase();
            if (!foundCommands.contains(command)) {
                foundCommands.add(command);
            }
        }
        if (foundCommands.isEmpty()) {
            return null;
        }
        String command = normalizeCommand(foundCommands.get(0));
        return new ParsedAction.Builder(command)
            .setParameters(FuzzyParameters.forCommand(response, command, context))
            .setReasoning("Extracted from fuzzy command detection: " + response)
            .setConfidence(0.4)
            .setValidation(ParsedAction.ValidationResult.REQUIRES_INFERENCE,
                          "Parameters may need inference")
            .addMetadata("parser", "fuzzy_command_extraction")
            .addMetadata("found_commands", foundCommands.toString())
            .build();
    }

    /** The command the first misspelled command word in the reply stands for. */
    private ParsedAction correctedTypoAction(String response, ParsingContext context) {
        for (String word : response.split("\\s+")) {
            String corrected = COMMAND_CORRECTIONS.get(word.toLowerCase());
            if (corrected != null) {
                return new ParsedAction.Builder(corrected)
                    .setParameters(FuzzyParameters.forCommand(response, corrected, context))
                    .setReasoning("Corrected typo '" + word + "' to '" + corrected + "': " + response)
                    .setConfidence(0.3)
                    .setValidation(ParsedAction.ValidationResult.REQUIRES_INFERENCE,
                                  "Command corrected from typo")
                    .addMetadata("parser", "fuzzy_typo_correction")
                    .addMetadata("original_typo", word)
                    .addMetadata("corrected_to", corrected)
                    .build();
            }
        }
        return null;
    }

    /** The command the reply's wording implies, file intents first when it names a file. */
    private ParsedAction attemptPatternInference(String response, ParsingContext context) {
        String lowerResponse = response.toLowerCase();
        Optional<String> command = containsFileReference(response)
                ? FILE_INTENTS.firstCuedIn(lowerResponse)
                : Optional.empty();
        return command.or(() -> GENERAL_INTENTS.firstCuedIn(lowerResponse))
            .map(inferred -> createInferredAction(inferred, response, context))
            .orElse(null);
    }

    private ParsedAction generateContextualGuess(String response, ParsingContext context) {
        if (NonActionableReplies.isNonActionable(response.toLowerCase())) {
            return null;
        }
        String suggestedCommand = context.suggestCommand();
        if (suggestedCommand == null) {
            suggestedCommand = "read"; // Default to read as safest option
        }
        return new ParsedAction.Builder(suggestedCommand)
            .setParameters(FuzzyParameters.forCommand(response, suggestedCommand, context))
            .setReasoning("Best guess based on context: " + response)
            .setConfidence(0.2)
            .setValidation(ParsedAction.ValidationResult.REQUIRES_INFERENCE,
                          "Action generated from contextual guess")
            .addMetadata("parser", "fuzzy_contextual_guess")
            .addMetadata("context_suggestion", suggestedCommand)
            .build();
    }

    /**
     * Maps a verb spotted in prose to the command it means.
     *
     * <p>The synonym table lives in {@link CommandAliases}, shared with the dispatchers, so a verb
     * cannot mean one command here and another when the action is run. This copy of it also mapped
     * {@code search} to {@code grep}, which shadowed a registered command: {@code search} finds code
     * by meaning across the project index and {@code grep} finds literal text, so a model asking for
     * one was given the other.</p>
     *
     * <p>{@code find} and {@code locate} are resolved here rather than in the shared table because
     * they are ambiguous -- file contents ({@code grep}) or file names ({@code glob}). This strategy
     * only reaches them from prose, where a search pattern is what it can extract, so contents is
     * the reading it commits to; the shared table stays out of the guess.</p>
     */
    private static String normalizeCommand(String command) {
        String lower = command.toLowerCase();
        if (lower.equals("find") || lower.equals("locate")) {
            return "grep";
        }
        return CommandAliases.canonicalize(command);
    }

    private static boolean containsFileReference(String response) {
        return FuzzyParameters.FILE_LIKE_PATTERN.matcher(response).find()
               || FILE_EXTENSIONS.stream().anyMatch(response::contains);
    }

    private ParsedAction createInferredAction(String command, String response, ParsingContext context) {
        return new ParsedAction.Builder(command)
            .setParameters(FuzzyParameters.forCommand(response, command, context))
            .setReasoning("Inferred from pattern analysis: " + response)
            .setConfidence(0.35)
            .setValidation(ParsedAction.ValidationResult.REQUIRES_INFERENCE,
                          "Parameters inferred from patterns")
            .addMetadata("parser", "fuzzy_pattern_inference")
            .addMetadata("inferred_command", command)
            .build();
    }

    @Override
    public String getStrategyName() {
        return "Fuzzy Parser";
    }
    
    @Override
    public int getPriority() {
        return 5; // Lowest priority - last resort
    }
    
    @Override
    public boolean canHandle(String response) {
        // Can always attempt fuzzy parsing as last resort
        return response != null && !response.trim().isEmpty();
    }
    
    @Override
    public double getExpectedConfidence() {
        return 0.3; // Low confidence for fuzzy parsing
    }
    
    @Override
    public boolean isFallbackStrategy() {
        return true;
    }
    
    @Override
    public String getParsingErrorDetails(String response) {
        return "Fuzzy parsing failed - response may not contain actionable content. " +
               "Try using explicit command words like 'read', 'write', 'search', etc.";
    }
    
    @Override
    public String[] getExampleFormats() {
        return new String[] {
            "Look at the main file",
            "Need to check what's in config.json",
            "Find where the error occurs",
            "Change the title in index.html", 
            "Run a directory listing"
        };
    }
}