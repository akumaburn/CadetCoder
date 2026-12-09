package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.prompts.TemplatePromptBuilder;

import java.util.HashMap;

/**
 * What the AI makes of a search's results.
 *
 * <p>The domain filters were already applied to the results; they are also stated to the AI as the
 * user's intent, so the summary leans the same way the filtering did. Stateless.</p>
 */
final class WebSearchSummary {

    private WebSearchSummary() {
    }

    /**
     * Asks the AI to summarize the results.
     *
     * @param model         the model asked, and the template the request is written from
     * @param searchQuery   what was searched for
     * @param searchResults the filtered result lines
     * @param filter        the domains the user kept and dropped
     * @return the summary
     * @throws LLMException          when the completion call failed
     * @throws IllegalStateException when no AI client is available
     */
    static String of(ModelAccess model, String searchQuery, String searchResults,
                     DomainFilter filter) {
        String fullPrompt = TemplatePromptBuilder.webSearch(model.prompts())
                                                 .with("search_query", searchQuery)
                                                 .with("user_intent", userIntent(filter))
                                                 .with("search_results", searchResults)
                                                 .build();
        return model.completions().complete(new PromptData("", fullPrompt), new HashMap<>());
    }

    /** What the user wants from the results, with the domain filters as notes. */
    static String userIntent(DomainFilter filter) {
        StringBuilder userIntent =
                new StringBuilder("Please summarize the key findings from these search results.");
        if (!filter.allowed().isEmpty()) {
            userIntent.append("\nNote: Focus on results from these domains: ")
                      .append(String.join(", ", filter.allowed()));
        }
        if (!filter.blocked().isEmpty()) {
            userIntent.append("\nNote: Ignore results from these domains: ")
                      .append(String.join(", ", filter.blocked()));
        }
        return userIntent.toString();
    }
}
