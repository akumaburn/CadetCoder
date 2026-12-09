package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ContextMatch;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The iterative conversation of {@code search}: asking for a query and offering to refine it. */
public class SearchCommandStepsTest {

    private final ContextEngine       engine  = mock(ContextEngine.class);
    private final Map<String, Object> context = new HashMap<>();
    private SearchCommand             command;
    private TestOutputCapture         output;

    @Before
    public void setUp() {
        TestServices services = TestServices.create();
        command = new SearchCommand(services.conversation(), services.settings().getIndexing(),
                                    services.services().failures(), () -> engine);
        output  = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void asksForAQueryWhenNoneWasGiven() {
        StepResult result = command.executeStep(new String[0], context, null);

        assertThat(result.getNextPrompt()).isEqualTo("What would you like to search for in the codebase?");
        assertThat(context).containsEntry("step", "get_query");
    }

    @Test
    public void cancelsWhenTheQueryAnswerIsBlank() {
        context.put("step", "get_query");

        StepResult result = command.executeStep(null, context, "  ");

        assertThat(result.isComplete()).isTrue();
        assertThat(result.getOutput()).isEqualTo("No query provided, search cancelled");
    }

    @Test
    public void showsResultsAndOffersToRefine() throws Exception {
        when(engine.find(anyString())).thenReturn(List.of(match("src/A.java", "class A")));

        StepResult result = command.executeStep(new String[] {"class", "A"}, context, null);

        assertThat(result.getOutput()).startsWith("Found 1 result:");
        assertThat(result.getNextPrompt()).isEqualTo("Found 1 result. Would you like to refine your search?");
        assertThat(context).containsEntry("step", "refine_search").containsEntry("lastQuery", "class A");
    }

    @Test
    public void offersToRefineWhenNothingMatched() throws Exception {
        when(engine.find(anyString())).thenReturn(Collections.emptyList());
        context.put("step", "get_query");

        StepResult result = command.executeStep(null, context, " nothing ");

        assertThat(result.getOutput()).isEqualTo("No results found for: nothing");
        assertThat(context).containsEntry("step", "refine_search");
    }

    @Test
    public void quotesTheFirstThreeResultsWhenAskedToRefine() {
        context.put("step", "refine_search");
        context.put("results", List.of("r1", "r2", "r3", "r4"));

        StepResult result = command.executeStep(null, context, "Yes please");

        assertThat(result.getNextPrompt()).contains("- r1\n- r2\n- r3\n").doesNotContain("r4");
        assertThat(context).containsEntry("step", "get_refined_query");
    }

    @Test
    public void endsTheSearchWhenTheAnswerDeclines() {
        context.put("step", "refine_search");

        StepResult result = command.executeStep(null, context, "yes, but do not refine");

        assertThat(result.isComplete()).isTrue();
        assertThat(result.getOutput()).isEqualTo("Search completed");
    }

    @Test
    public void reportsAFailedSearchAsAFailedStep() throws Exception {
        when(engine.find(anyString())).thenThrow(new IllegalStateException("ContextEngine has been closed"));
        context.put("step", "get_refined_query");

        StepResult result = command.executeStep(null, context, "query");

        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).isEqualTo("Search error: ContextEngine has been closed");
    }

    @Test
    public void rejectsAStepItDoesNotKnow() {
        context.put("step", "elsewhere");

        StepResult result = command.executeStep(null, context, "query");

        assertThat(result.getOutput()).isEqualTo("Unknown step: elsewhere");
    }

    private static ContextMatch match(String path, String line) {
        return new ContextMatch(path, 1.0f, List.of(new ContextMatch.Line(1, line, true)), 0);
    }
}
