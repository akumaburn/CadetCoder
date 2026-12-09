package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What a {@code websearch} tells the AI the user wants from the results. */
public class WebSearchSummaryTest {

    @Test
    public void withoutFiltersOnlyTheRequestIsStated() {
        String intent = WebSearchSummary.userIntent(new DomainFilter(List.of(), List.of()));

        assertThat(intent).isEqualTo("Please summarize the key findings from these search results.");
    }

    @Test
    public void eachFilterIsStatedAsAnote() {
        String intent = WebSearchSummary.userIntent(
                new DomainFilter(List.of("a.com", "b.org"), List.of("spam.com")));

        assertThat(intent).isEqualTo("Please summarize the key findings from these search results."
                                     + "\nNote: Focus on results from these domains: a.com, b.org"
                                     + "\nNote: Ignore results from these domains: spam.com");
    }
}
