package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.IndexingConfig;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ContextEngineSource;
import com.eonmux.cadetcoder.context.ContextMatch;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;

import java.io.IOException;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Finds code by meaning, through the project's search index.
 *
 * <p>Given a query it prints what matched. Run iteratively, it asks for a query when none was
 * given and offers to refine the search once the results are in.</p>
 *
 * <p>Not thread-safe: the registry reuses one instance, and a run keeps its logging state in
 * fields.</p>
 */
@Command (name = "search", description = "Find code by meaning, using the project index")
public final class SearchCommand extends LoggingCommandSupport implements IterativeCommand {

    /** How many of the earlier results the refinement question quotes back. */
    private static final int QUOTED_RESULTS = 3;

    private static final Pattern DECLINED     = Pattern.compile(".*\\b(no|not|don't|do not|never)\\b.*");
    private static final Pattern REFINE_ASKED = Pattern.compile(".*\\brefine\\b.*");

    /** The model settings and permission modes the dialogue runs under. */
    private final ConversationSettings         conversation;
    /** The indexing settings, which say where the index is and how fresh it is. */
    private final IndexingConfig indexing;
    /** The reporter of a search that failed outright. */
    private final FailureReporter              failures;
    /** The project's search index, opened by the first search. */
    private final ContextEngineSource          index;

    /**
     * @param conversation the model settings and permission modes the dialogue runs under
     * @param indexing     the indexing settings, which say where the index is and how fresh it is
     * @param failures     the reporter of a search that failed outright
     * @param index        the project's search index, opened by the first search
     */
    public SearchCommand(ConversationSettings conversation, IndexingConfig indexing,
                         FailureReporter failures, ContextEngineSource index) {
        this.conversation = Objects.requireNonNull(conversation, "conversation");
        this.indexing     = Objects.requireNonNull(indexing, "indexing");
        this.failures     = Objects.requireNonNull(failures, "failures");
        this.index        = Objects.requireNonNull(index, "index");
    }

    @Override
    public int execute(String[] args) {
        startCommandLogging("search", args);
        logStep("Initializing search command");
        if (args == null || args.length == 0) {
            logStep("No query provided, starting iterative mode");
            int result = new IterativeExecutor(conversation).execute(this, args);
            completeCommandLogging(result);
            return result;
        }
        String searchQuery = String.join(" ", args);
        logStep("Direct search execution", String.format("Query: '%s'", searchQuery));
        try {
            searchAndShow(searchQuery);
        } catch (IndexSearchException e) {
            logError("execute", "Search execution failed", e.failure());
            failures.handleException(e.failure());
            completeCommandLogging(1);
            return 1;
        }
        completeCommandLogging(0);
        return 0;
    }

    private void searchAndShow(String searchQuery) throws IndexSearchException {
        long               searchStartTime = conversation.ticker().nanos();
        List<ContextMatch> matches         = runSearch(searchQuery);
        // Stopped where the search stops, so the figure logged as "Context search" does not also
        // carry the config read and directory listing of the freshness report.
        long searchDuration = conversation.ticker().since(searchStartTime).toMillis();
        // Reported after the search, which brings the index up to date: asked beforehand, it said
        // "results may be incomplete" and then returned complete results.
        printIndexFreshness();

        logPerformance("Context search", searchDuration);
        logDataProcessing("search", "results", matches.size(), searchDuration);
        if (matches.isEmpty()) {
            logWarning("No search results", String.format("No snippets found for query: '%s'", searchQuery));
            OutputFormatter.printWarning("No relevant snippets found.");
        } else {
            logStep("Search completed successfully", String.format("Found %d matches", matches.size()));
            SearchReport.show(matches);
        }
    }

    @Override
    public String getUsage() {
        return "search \"<query>\"";
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String step = (String) context.getOrDefault("step", "initial");
        switch (step) {
            case "initial":
                return firstStep(args, context);
            case "get_query":
                return searchAnswer(llmResponse, context, "No query provided, search cancelled");
            case "refine_search":
                return refineStep(llmResponse, context);
            case "get_refined_query":
                return searchAnswer(llmResponse, context, "No refined query provided");
            default:
                return StepResult.failure("Unknown step: " + step, context);
        }
    }

    private StepResult firstStep(String[] args, Map<String, Object> context) {
        if (args == null || args.length == 0) {
            context.put("step", "get_query");
            return StepResult.continuing("No search query provided", context,
                    "What would you like to search for in the codebase?");
        }
        return performSearch(String.join(" ", args), context);
    }

    private StepResult searchAnswer(String llmResponse, Map<String, Object> context, String noAnswer) {
        if (llmResponse != null && !llmResponse.trim().isEmpty()) {
            return performSearch(llmResponse.trim(), context);
        }
        return StepResult.failure(noAnswer, context);
    }

    private StepResult refineStep(String llmResponse, Map<String, Object> context) {
        if (!asksToRefine(llmResponse)) {
            return StepResult.success("Search completed", context);
        }
        context.put("step", "get_refined_query");
        return StepResult.continuing("Refining search...", context, refinementPrompt(context.get("results")));
    }

    /** Whether an answer to "refine your search?" says yes and nothing that takes it back. */
    private static boolean asksToRefine(String llmResponse) {
        if (llmResponse == null) {
            return false;
        }
        String  response    = llmResponse.trim().toLowerCase();
        boolean affirmative = "y".equals(response) || response.startsWith("yes")
                              || REFINE_ASKED.matcher(response).matches();
        return affirmative && !DECLINED.matcher(response).matches();
    }

    private static String refinementPrompt(Object earlierResults) {
        StringBuilder prompt = new StringBuilder("Based on these results:\n");
        if (earlierResults instanceof List<?> previous) {
            for (int i = 0; i < Math.min(QUOTED_RESULTS, previous.size()); i++) {
                prompt.append("- ").append(previous.get(i)).append("\n");
            }
        }
        return prompt.append("\nWhat refined search query would help find more relevant results?").toString();
    }

    private StepResult performSearch(String query, Map<String, Object> context) {
        logStep("Performing iterative search", String.format("Query: '%s'", query));
        long               searchStartTime = conversation.ticker().nanos();
        List<ContextMatch> matches;
        try {
            matches = runSearch(query);
        } catch (IndexSearchException e) {
            logError("performSearch", "Iterative search failed", e.failure());
            return StepResult.failure("Search error: " + e.failure().getMessage(), context);
        }
        long searchDuration = conversation.ticker().since(searchStartTime).toMillis();
        logPerformance("Iterative context search", searchDuration);
        logDataProcessing("iterative_search", "results", matches.size(), searchDuration);
        return matches.isEmpty() ? noResultsStep(query, context) : resultsStep(query, matches, context);
    }

    private StepResult noResultsStep(String query, Map<String, Object> context) {
        logWarning("No iterative search results", String.format("No snippets found for query: '%s'", query));
        context.put("step", "refine_search");
        context.put("lastQuery", query);
        context.put("results", Collections.<String>emptyList());
        return StepResult.continuing("No results found for: " + query, context,
                "No snippets found. Would you like to refine your search query?");
    }

    private StepResult resultsStep(String query, List<ContextMatch> matches, Map<String, Object> context) {
        // Rendered for the model here, because the refinement step quotes them back and a
        // ContextMatch is not what that prompt carries.
        List<String> rendered = new ArrayList<>();
        for (ContextMatch match : matches) {
            rendered.add(match.forPrompt());
        }
        context.put("results", rendered);
        context.put("lastQuery", query);
        context.put("step", "refine_search");
        logStep("Iterative search completed", String.format("Found %d matches", matches.size()));

        StringBuilder output = new StringBuilder("Found ").append(matches.size())
                .append(matches.size() == 1 ? " result:\n\n" : " results:\n\n");
        for (String snippet : rendered) {
            output.append(snippet).append("\n");
        }
        return StepResult.continuing(output.toString(), context,
                "Found " + matches.size() + (matches.size() == 1 ? " result." : " results.")
                + " Would you like to refine your search?");
    }

    /**
     * Runs a context search.
     *
     * <p>The query goes in as the user typed it. {@link ContextEngine} builds the query from the
     * words the analyzer finds in the text and never hands it to a query parser, so no character in
     * it is syntax. Escaping here would put backslashes into the text that the analyzer would then
     * have to make terms of. A query with no words in it matches nothing.</p>
     *
     * @param rawQuery the query text, as the user typed it
     * @return the matching files and the lines that matched, empty when nothing matched
     * @throws IndexSearchException if the index cannot be opened or read
     */
    private List<ContextMatch> runSearch(String rawQuery) throws IndexSearchException {
        try {
            return index.open().find(rawQuery == null ? "" : rawQuery);
        } catch (IOException | IllegalStateException e) {
            throw new IndexSearchException(e);
        }
    }

    /** The freshness note is advisory, so a failure to work it out never fails the search. */
    private void printIndexFreshness() {
        try {
            IndexFreshness.report(indexing, conversation.clock());
        } catch (SecurityException | DateTimeException e) {
            logWarning("Index freshness", "Could not determine index build time: " + e.getMessage());
        }
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (args == null || args.length == 0) {
            return "The user wants to search the codebase but didn't specify what to search for. What should we search for?";
        }
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        // Iterative whether or not a query was given, so that results can be refined.
        return true;
    }
}
