package com.eonmux.cadetcoder.ai.parsing;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the engine does to a parsed result before screening it: fills in parameters an inferred
 * action left for inference, and resolves explicitly relative paths against the working directory.
 */
final class ActionRefinement {

    /** The pattern a search request is best served by, by the words that signal it. */
    private static final CueTable SEARCH_PATTERNS = CueTable.of(List.of(
        Map.entry("class.*", List.of("class")),
        Map.entry("function.*|def .*", List.of("function", "method")),
        Map.entry("var .*|let .*|const .*", List.of("variable")),
        Map.entry("import.*", List.of("import")),
        Map.entry("TODO|FIXME", List.of("todo")),
        Map.entry("error|Error|ERROR", List.of("error"))));

    private ActionRefinement() {}

    /**
     * The result with each action refined, marked as post-processed.
     *
     * @param result       the result the strategies settled on
     * @param context      what the engine knows about this turn
     * @param usedStrategy the strategy that produced it
     * @return a new result; the given one is not changed
     */
    static ParsedResponse refined(ParsedResponse result, ParsingContext context, ParsingStrategy usedStrategy) {
        List<ParsedAction> enhancedActions = new ArrayList<>();
        for (ParsedAction action : result.getActions()) {
            enhancedActions.add(enhanceAction(action, context));
        }
        ParsedResponse.Builder enhancedBuilder = new ParsedResponse.Builder(
            result.getResult(), result.getStrategyUsed(), result.getOriginalResponse())
            .addActions(enhancedActions)
            .setConfidence(result.getConfidence())
            .setProcessingTime(result.getProcessingTimeMs())
            .addMetadata("post_processed", true)
            .addMetadata("strategy_used", usedStrategy.getStrategyName())
            .addMetadata("enhancement_applied", true);
        result.getErrors().forEach(enhancedBuilder::addError);
        result.getWarnings().forEach(enhancedBuilder::addWarning);
        return enhancedBuilder.build();
    }

    private static ParsedAction enhanceAction(ParsedAction action, ParsingContext context) {
        if (action.getValidation() == ParsedAction.ValidationResult.REQUIRES_INFERENCE) {
            return applyParameterInference(action, context);
        }
        if (action.requiresFileAccess() && action.getFilePath() != null) {
            String resolvedPath = resolveFilePath(action.getFilePath(), context);
            if (!resolvedPath.equals(action.getFilePath())) {
                return action.withParameter("file_path", resolvedPath);
            }
        }
        return action;
    }

    /** The action with its missing path and search pattern inferred from the request, if any were. */
    private static ParsedAction applyParameterInference(ParsedAction action, ParsingContext context) {
        Map<String, Object> inferredParams = new HashMap<>(action.getParameters());
        boolean pathInferred    = putInferredFilePath(action, context, inferredParams);
        boolean patternInferred = putInferredPattern(action, context, inferredParams);
        if (!pathInferred && !patternInferred) {
            return action;
        }
        return new ParsedAction.Builder(action.getCommand())
            .setParameters(inferredParams)
            .setReasoning(action.getReasoning() + " [Parameters inferred]")
            .setConfidence(Math.max(0.5, action.getConfidence() * 0.9)) // Slight confidence penalty
            .setValidation(ParsedAction.ValidationResult.VALID, "Parameters inferred successfully")
            .addMetadata("inference_applied", true)
            .build();
    }

    private static boolean putInferredFilePath(ParsedAction action, ParsingContext context,
                                               Map<String, Object> inferredParams) {
        if (!action.requiresFileAccess() || action.getFilePath() != null) {
            return false;
        }
        List<String> potentialPaths = context.extractPotentialFilePaths();
        if (potentialPaths.isEmpty()) {
            return false;
        }
        inferredParams.put("file_path", potentialPaths.get(0));
        return true;
    }

    private static boolean putInferredPattern(ParsedAction action, ParsingContext context,
                                              Map<String, Object> inferredParams) {
        if (!action.getCommand().equals("grep") || action.hasParameter("pattern")
            || context.getUserRequest() == null) {
            return false;
        }
        Optional<String> pattern = SEARCH_PATTERNS.firstCuedIn(context.getUserRequest().toLowerCase());
        pattern.ifPresent(inferred -> inferredParams.put("pattern", inferred));
        return pattern.isPresent();
    }

    /**
     * Only explicitly relative paths are rewritten. A bare name is left alone: resolving it against
     * the project would mean guessing which file the model meant, and a wrong guess here silently
     * retargets the command at a file the caller never named.
     */
    private static String resolveFilePath(String filePath, ParsingContext context) {
        if (filePath.startsWith("./") || filePath.startsWith("../")) {
            return Paths.get(context.getWorkingDirectory(), filePath).normalize().toString();
        }
        return filePath;
    }
}
