package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;

@Command (name = "websearch", description = "Search the web and summarize what comes back")
public final class WebSearchCommand implements IterativeCommand, Callable<Integer> {

    private static final String REFINE_QUESTION =
            "Would you like to refine your search or look for something specific in these results? (yes/no)";

    /** The model settings and permission modes the dialogue runs under. */
    private final ConversationSettings conversation;

    /** Where a query is sent and its answers read back from. */
    private final WebSearchSource search;

    /**
     * @param conversation the model settings and permission modes the dialogue runs under
     * @param search       where a query is sent and its answers read back from
     */
    public WebSearchCommand(ConversationSettings conversation, WebSearchSource search) {
        this.conversation = Objects.requireNonNull(conversation, "conversation");
        this.search       = Objects.requireNonNull(search, "search");
    }

    @Parameters (index = "0..*", description = "The search query")
    private String[] queryParts;

    @Option (names = {"-a", "--allow"}, description = "Only include results from these domains")
    private String[] allowedDomains;

    @Option (names = {"-b", "--block"}, description = "Exclude results from these domains")
    private String[] blockedDomains;

    @Option (names = {"-n", "--num-results", "--num"}, description = "Number of results to fetch")
    private Integer numResults = SearchRequest.DEFAULT_RESULTS;

    private final Map<String, IterativeStep> steps = Map.of(
            "initial", (args, context, reply) -> initial(args, context),
            "get_query", this::getQuery,
            "ask_filters", (args, context, reply) -> askFilters(args, context, reply),
            "get_filters", (args, context, reply) -> getFilters(args, context, reply),
            "perform_search", (args, context, reply) -> performSearch(args, context),
            "analyze_results", (args, context, reply) -> analyzeResults(context),
            "ask_refine", (args, context, reply) -> askRefine(context, reply),
            "get_refinement", this::getRefinement);

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String        step = (String) context.getOrDefault("step", "initial");
        IterativeStep next = steps.get(step);
        if (next == null) {
            return StepResult.failure("Unknown step: " + step, context);
        }
        return next.take(args, context, llmResponse);
    }

    /** Moves straight on to whatever step the context now names. */
    private StepResult advance(String[] args, Map<String, Object> context) {
        return executeStep(args, context, null);
    }

    private StepResult initial(String[] args, Map<String, Object> context) {
        if (args.length == 0) {
            context.put("step", "get_query");
            return StepResult.continuing("No search query provided", context,
                    "What would you like to search for?");
        }
        SearchRequest request = SearchRequest.parse(args);
        if (request.error() != null) {
            return StepResult.failure(request.error(), context);
        }
        context.put("query", request.query());
        context.put("allowed", new ArrayList<>(request.filter().allowed()));
        context.put("blocked", new ArrayList<>(request.filter().blocked()));
        context.put("maxResults", request.maxResults());
        context.put("step", "perform_search");
        return advance(args, context);
    }

    private StepResult getQuery(String[] args, Map<String, Object> context, String reply) {
        if (reply == null || reply.trim().isEmpty()) {
            return StepResult.failure("No search query provided, cancelled", context);
        }
        context.put("query", reply.trim());
        context.put("allowed", new ArrayList<String>());
        context.put("blocked", new ArrayList<String>());
        context.put("maxResults", SearchRequest.DEFAULT_RESULTS);
        // In non-interactive mode there is no human to answer the domain-filter wizard (finding
        // websearch-2); skip prompting and proceed with the safe default of no domain filters.
        if (!InteractivePrompts.isOn()) {
            context.put("step", "perform_search");
            return advance(args, context);
        }
        context.put("step", "ask_filters");
        return StepResult.continuing("Query: " + reply.trim(), context,
                "Would you like to filter results by domain? (yes/no)");
    }

    private StepResult askFilters(String[] args, Map<String, Object> context, String reply) {
        if (reply != null && reply.toLowerCase().contains("yes")) {
            context.put("step", "get_filters");
            return StepResult.continuing("",
                    context,
                    "Please specify domain filters. You can allow specific domains (e.g., 'allow: example.com') or block domains (e.g., 'block: spam.com')");
        }
        context.put("step", "perform_search");
        return advance(args, context);
    }

    private StepResult getFilters(String[] args, Map<String, Object> context, String reply) {
        if (reply != null && !reply.trim().isEmpty()) {
            DomainFilter answered = filterIn(context).withAnswer(reply);
            context.put("allowed", new ArrayList<>(answered.allowed()));
            context.put("blocked", new ArrayList<>(answered.blocked()));
        }
        context.put("step", "perform_search");
        return advance(args, context);
    }

    /**
     * Performs the search, with the result count and the domain filters enforced on the parsed
     * results before they reach the AI (finding 13), not merely passed as advisory prompt hints.
     */
    private StepResult performSearch(String[] args, Map<String, Object> context) {
        if (!(context.get("allowed") instanceof List && context.get("blocked") instanceof List
              && context.get("maxResults") instanceof Integer)) {
            return StepResult.failure("Missing required context for search", context);
        }
        String searchQuery = (String) context.get("query");
        OutputFormatter.printInfo("Searching for: " + searchQuery);
        try {
            SearchPage page = search.fetch(searchQuery);
            context.put("searchResults", InstantAnswers.summarised(
                    page, (int) context.get("maxResults"), filterIn(context)));
        } catch (IOException | URISyntaxException | IllegalArgumentException e) {
            return StepResult.failure("Search failed: " + e.getMessage(), context);
        }
        context.put("step", "analyze_results");
        return advance(args, context);
    }

    /** The domain filter the context holds; a list it does not hold is taken as empty. */
    private static DomainFilter filterIn(Map<String, Object> context) {
        return new DomainFilter((List<String>) context.get("allowed"),
                                (List<String>) context.get("blocked"));
    }

    private StepResult analyzeResults(Map<String, Object> context) {
        String searchQuery   = (String) context.get("query");
        String searchResults = (String) context.get("searchResults");

        // Short-circuit when the search returned nothing usable (finding websearch-4): there is
        // nothing to summarize, so report it directly instead of spending an LLM call on an
        // empty/no-match payload.
        if (InstantAnswers.isEmpty(searchResults)) {
            return reported("No results found for: " + searchQuery, context);
        }
        if (!(context.get("allowed") instanceof List && context.get("blocked") instanceof List)) {
            return StepResult.failure("Missing required context for analysis", context);
        }
        OutputFormatter.printInfo("Processing search results...");
        try {
            return reported(SearchSummary.of(conversation.model(), searchQuery, searchResults,
                                              filterIn(context)), context);
        } catch (LLMException | IllegalStateException e) {
            return StepResult.failure("Error analyzing results: " + e.getMessage(), context);
        }
    }

    /** Shows the summary, keeps it in the context, and asks whether to refine the search. */
    private static StepResult reported(String summary, Map<String, Object> context) {
        OutputFormatter.printHeader("Search Results Summary:");
        UnifiedOutput.println(summary);
        context.put("summary", summary);
        return askToRefine(context);
    }

    private static StepResult askToRefine(Map<String, Object> context) {
        context.put("step", "ask_refine");
        return StepResult.continuing("", context, REFINE_QUESTION);
    }

    private static StepResult askRefine(Map<String, Object> context, String reply) {
        // In non-interactive mode there is nobody to answer the refine wizard (finding
        // websearch-2); complete with the safe default of no refinement.
        if (InteractivePrompts.isOn() && reply != null && reply.toLowerCase().contains("yes")) {
            context.put("step", "get_refinement");
            return StepResult.continuing("", context,
                    "What would you like to search for or how should I refine the search?");
        }
        return StepResult.success("Search completed successfully", context);
    }

    private StepResult getRefinement(String[] args, Map<String, Object> context, String reply) {
        if (reply == null || reply.trim().isEmpty()) {
            return StepResult.success("No refinement provided, search complete", context);
        }
        String originalQuery = (String) context.get("query");
        context.put("query", originalQuery + " " + reply.trim());
        context.put("step", "perform_search");
        return advance(args, context);
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (args.length == 0) {
            return "The user wants to search the web but didn't specify what to search for. What should we search?";
        }
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        // Always support iterative execution for better interaction
        return true;
    }

    @Override
    public Integer call() {
        return execute(SearchRequest.argv(queryParts, allowedDomains, blockedDomains, numResults));
    }

    @Override
    public int execute(String[] args) {
        // Use iterative executor for better multi-step handling
        IterativeExecutor executor = new IterativeExecutor(conversation);
        return executor.execute(this, args);
    }

    @Override
    public String getUsage() {
        // Document the filter/result-count flags so they are advertised, not just silently parsed
        // (finding websearch-1). These options are accepted by both the picocli binding and the
        // manual arg parser in executeStep.
        return "websearch <query> [-a|--allow <domain>]... [-b|--block <domain>]... "
                + "[-n|--num-results <num>]\n"
                + "  -a, --allow <domain>        Only include results from this domain (repeatable)\n"
                + "  -b, --block <domain>        Exclude results from this domain (repeatable)\n"
                + "  -n, --num-results <num>     Number of results to fetch, or --num (1-" + SearchRequest.MAX_RESULTS
                + ", default " + SearchRequest.DEFAULT_RESULTS + ")";
    }
}