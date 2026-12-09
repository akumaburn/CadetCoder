package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.*;

import java.io.IOException;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

public class WebSearchCommandTest {

    /** What the stand-in search service answers: four related topics across three hosts. */
    private static final String FOUND = "{\"RelatedTopics\":["
            + "{\"FirstURL\":\"https://en.wikipedia.org/a\",\"Text\":\"Alpha\"},"
            + "{\"FirstURL\":\"https://spam.example/b\",\"Text\":\"Bravo\"},"
            + "{\"FirstURL\":\"https://docs.example/c\",\"Text\":\"Charlie\"},"
            + "{\"FirstURL\":\"https://en.wikipedia.org/d\",\"Text\":\"Delta\"}"
            + "]}";

    /** What the stand-in model summarises any search as. */
    private static final String SUMMARY = "Alpha and Charlie are the two relevant results.";

    private WebSearchCommand  webSearchCommand;
    private TestOutputCapture outputCapture;
    private StubbedProvider   model;
    private List<String>      searched;

    @Before
    public void setUp() {
        model            = StubbedProvider.answering(SUMMARY, SUMMARY, SUMMARY);
        searched         = new ArrayList<>();
        webSearchCommand = new WebSearchCommand(TestServices.answeredBy(model).conversation(),
                                                query -> {
                                                    searched.add(query);
                                                    return new WebSearchPage(FOUND, false);
                                                });
        outputCapture    = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        // Some tests toggle non-interactive mode; always restore the default so they don't leak.
        System.clearProperty("cadet.interactive");
        outputCapture.restore();
    }

    @Test
    public void testExecuteStep_NoQuery() {
        Map<String, Object> context = new HashMap<>();
        String[]            args    = {};

        StepResult result = webSearchCommand.executeStep(args, context, "");

        assertThat(result).isNotNull();
        assertThat(result.isComplete()).isFalse();
        assertThat(context.get("step")).isEqualTo("get_query");
    }

    @Test
    public void testExecuteStep_WithQuery() {
        Map<String, Object> context = new HashMap<>();
        String[]            args    = {"test", "query"};

        StepResult result = webSearchCommand.executeStep(args, context, "");

        assertThat(searched).containsExactly("test query");
        assertThat(context.get("summary")).isEqualTo(SUMMARY);
        assertThat(context.get("step")).isEqualTo("ask_refine");
        assertThat(result.isComplete()).isFalse();
        assertThat(outputCapture.getAllOutput()).contains("Searching for: test query")
                                                .contains(SUMMARY);
    }

    @Test
    public void testExecuteStep_WithDomainFilters() {
        Map<String, Object> context = new HashMap<>();
        String[]            args    = {"test", "-a", "example", "-b", "spam.example", "-n", "10"};

        webSearchCommand.executeStep(args, context, "");

        assertThat(context.get("query")).isEqualTo("test");
        assertThat(context.get("maxResults")).isEqualTo(10);
        assertThat((String) context.get("searchResults"))
                .as("the filters are held to on what was found, before the model sees any of it")
                .contains("docs.example/c")
                .doesNotContain("spam.example")
                .doesNotContain("wikipedia.org");
        assertThat(model.lastUserPrompt())
                .contains("Ignore results from these domains: spam.example")
                .doesNotContain("spam.example/b");
    }

    @Test
    public void aSearchThatCannotBeMadeFailsWithTheReason() {
        WebSearchCommand unreachable = new WebSearchCommand(
                TestServices.answeredBy(model).conversation(), query -> {
                    throw new IOException("Search API error: 503");
                });

        StepResult result = unreachable.executeStep(new String[] {"test"}, new HashMap<>(), "");

        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).isEqualTo("Search failed: Search API error: 503");
        assertThat(model.asked()).as("nothing was found, so nothing was summarised").isEmpty();
    }

    @Test
    public void testExecuteStep_InvalidNumberFormat() {
        Map<String, Object> context = new HashMap<>();
        String[]            args    = {"test", "-n", "invalid"};

        // A non-numeric --num-results is now handled gracefully (returns a completed
        // StepResult with an explanatory message) instead of throwing an uncaught
        // NumberFormatException that would crash the command.
        StepResult result = webSearchCommand.executeStep(args, context, "");

        assertThat(result).isNotNull();
        assertThat(result.isComplete()).isTrue();
        assertThat(result.getOutput()).contains("Invalid value for --num-results");
    }

    @Test
    public void testExecuteStep_NumResultsBelowRange() {
        // --num-results below 1 is rejected up front (finding 45).
        Map<String, Object> context = new HashMap<>();
        String[]            args    = {"test", "-n", "0"};

        StepResult result = webSearchCommand.executeStep(args, context, "");

        assertThat(result).isNotNull();
        assertThat(result.isComplete()).isTrue();
        assertThat(result.getOutput()).contains("--num-results must be between 1 and");
    }

    @Test
    public void testExecuteStep_NumResultsAboveRange() {
        // --num-results above the cap is rejected up front (finding 45).
        Map<String, Object> context = new HashMap<>();
        String[]            args    = {"test", "-n", "999999999"};

        StepResult result = webSearchCommand.executeStep(args, context, "");

        assertThat(result).isNotNull();
        assertThat(result.isComplete()).isTrue();
        assertThat(result.getOutput()).contains("--num-results must be between 1 and");
    }

    @Test
    public void testExecuteStep_NumResultsNegative() {
        Map<String, Object> context = new HashMap<>();
        String[]            args    = {"test", "-n", "-5"};

        StepResult result = webSearchCommand.executeStep(args, context, "");

        assertThat(result).isNotNull();
        assertThat(result.isComplete()).isTrue();
        assertThat(result.getOutput()).contains("--num-results must be between 1 and");
    }

    @Test
    public void testFilterAndLimitResults_SlicesAndFilters() throws Exception {
        // DuckDuckGo-shaped JSON with four related topics across three hosts (finding 13).
        String json = "{\"RelatedTopics\":["
                + "{\"FirstURL\":\"https://en.wikipedia.org/a\",\"Text\":\"Alpha\"},"
                + "{\"FirstURL\":\"https://spam.example/b\",\"Text\":\"Bravo\"},"
                + "{\"FirstURL\":\"https://docs.example/c\",\"Text\":\"Charlie\"},"
                + "{\"FirstURL\":\"https://en.wikipedia.org/d\",\"Text\":\"Delta\"}"
                + "]}";


        // Block spam.example, allow nothing specific, limit to 2 results.
        String filtered = InstantAnswers.summarised(new WebSearchPage(json, false), 2,
                new DomainFilter(List.of(), List.of("spam.example")));

        assertThat(filtered).contains("en.wikipedia.org/a");
        assertThat(filtered).contains("docs.example/c");
        assertThat(filtered).doesNotContain("spam.example");
        // Sliced to maxResults=2, so the second wikipedia entry is excluded.
        assertThat(filtered).doesNotContain("en.wikipedia.org/d");
    }

    @Test
    public void testFilterAndLimitResults_AllowListEnforced() throws Exception {
        String json = "{\"RelatedTopics\":["
                + "{\"FirstURL\":\"https://en.wikipedia.org/a\",\"Text\":\"Alpha\"},"
                + "{\"FirstURL\":\"https://other.example/b\",\"Text\":\"Bravo\"}"
                + "]}";


        // Allow only wikipedia.org; subdomain en.wikipedia.org must match, other.example must not.
        String filtered = InstantAnswers.summarised(new WebSearchPage(json, false), 10,
                new DomainFilter(List.of("wikipedia.org"), List.of()));

        assertThat(filtered).contains("en.wikipedia.org/a");
        assertThat(filtered).doesNotContain("other.example");
    }

    @Test
    public void testFilterAndLimitResults_NonJsonFallsBack() throws Exception {

        String raw = "not json at all";
        String result = InstantAnswers.summarised(new WebSearchPage(raw, false), 5,
                new DomainFilter(List.of(), List.of()));

        assertThat(result).isEqualTo(raw);
    }

    @Test
    public void testExecuteStep_AskRefineNonInteractive_SkipsPrompt() {
        // websearch-2: in non-interactive mode the refine wizard must not prompt; it completes.
        System.setProperty("cadet.interactive", "false");
        Map<String, Object> context = new HashMap<>();
        context.put("step", "ask_refine");

        // llmResponse "yes" would normally advance to get_refinement in interactive mode.
        StepResult result = webSearchCommand.executeStep(new String[] {}, context, "yes");

        assertThat(result).isNotNull();
        assertThat(result.isComplete()).isTrue();
        assertThat(result.isError()).isFalse();
        assertThat(result.getOutput()).contains("Search completed successfully");
    }

    @Test
    public void testExecuteStep_AskRefineInteractive_StillPrompts() {
        // Guard: interactive mode preserves the existing refine wizard behavior.
        System.setProperty("cadet.interactive", "true");
        Map<String, Object> context = new HashMap<>();
        context.put("step", "ask_refine");

        StepResult result = webSearchCommand.executeStep(new String[] {}, context, "yes");

        assertThat(result).isNotNull();
        assertThat(result.isComplete()).isFalse();
        assertThat(context.get("step")).isEqualTo("get_refinement");
    }

    @Test
    public void testExecuteStep_AnalyzeEmptyResults_ShortCircuits() {
        // websearch-4: zero/empty results must not invoke the LLM; report "no results" directly.
        Map<String, Object> context = new HashMap<>();
        context.put("step", "analyze_results");
        context.put("query", "obscure query");
        context.put("searchResults", "");
        context.put("allowed", new ArrayList<String>());
        context.put("blocked", new ArrayList<String>());

        StepResult result = webSearchCommand.executeStep(new String[] {}, context, null);

        assertThat(result).isNotNull();
        // Advances to ask_refine without throwing or calling the AI (no network/AI in this test).
        assertThat(context.get("step")).isEqualTo("ask_refine");
        assertThat((String) context.get("summary")).contains("No results found for: obscure query");
    }

    @Test
    public void testExecuteStep_AnalyzeNoMatchSentinel_ShortCircuits() {
        // The domain-filter "no match" sentinel is also treated as empty (no LLM call).
        Map<String, Object> context = new HashMap<>();
        context.put("step", "analyze_results");
        context.put("query", "q");
        context.put("searchResults", "No results matched the requested domain filters.");
        context.put("allowed", new ArrayList<String>());
        context.put("blocked", new ArrayList<String>());

        StepResult result = webSearchCommand.executeStep(new String[] {}, context, null);

        assertThat(result).isNotNull();
        assertThat(context.get("step")).isEqualTo("ask_refine");
        assertThat((String) context.get("summary")).contains("No results found for: q");
    }

    @Test
    public void testIsEmptyResults_Variants() throws Exception {
        assertThat(InstantAnswers.isEmpty(null)).isTrue();
        assertThat(InstantAnswers.isEmpty("   ")).isTrue();
        assertThat(InstantAnswers.isEmpty(
                "No results matched the requested domain filters.")).isTrue();
        assertThat(InstantAnswers.isEmpty(
                "Search results were truncated at 1048576 bytes and could not be parsed. No usable results available.")).isTrue();
        assertThat(InstantAnswers.isEmpty("https://example.com - Real result")).isFalse();
    }

    @Test
    public void testFilterAndLimitResults_TruncatedUnparseable_NotDumpedRaw() throws Exception {
        // websearch-5: a truncated, unparseable body must NOT be dumped raw; return a note.

        // Malformed JSON cut off mid-stream, with truncated=true.
        String malformed = "{\"RelatedTopics\":[{\"FirstURL\":\"https://en.wikipedia.org/a\",\"Te";
        String result = InstantAnswers.summarised(new WebSearchPage(malformed, true), 5,
                new DomainFilter(List.of(), List.of()));

        assertThat(result).doesNotContain("FirstURL");
        assertThat(result).contains("truncated");
        assertThat(result).contains("No usable results available");
    }

    @Test
    public void testFilterAndLimitResults_NonTruncatedNonJson_StillFallsBack() throws Exception {
        // Guard: a complete (non-truncated) non-JSON body keeps the existing raw fallback.

        String raw = "not json at all";
        String result = InstantAnswers.summarised(new WebSearchPage(raw, false), 5,
                new DomainFilter(List.of(), List.of()));

        assertThat(result).isEqualTo(raw);
    }

    @Test
    public void testGetUsage_DocumentsFilterFlags() {
        // websearch-1: the -a/-b/-n flags must be advertised in usage.
        String usage = webSearchCommand.getUsage();
        assertThat(usage).contains("--allow");
        assertThat(usage).contains("--block");
        assertThat(usage).contains("--num-results");
        assertThat(usage).contains("-a");
        assertThat(usage).contains("-b");
        assertThat(usage).contains("-n");
    }

    @Test
    public void testExecuteStep_GetQueryResponse() {
        Map<String, Object> context = new HashMap<>();
        context.put("step", "get_query");

        StepResult result = webSearchCommand.executeStep(new String[] {}, context, "java tutorial");

        assertThat(result).isNotNull();
        assertThat(context.get("query")).isEqualTo("java tutorial");
        assertThat(context.get("step")).isEqualTo("ask_filters");
    }

    @Test
    public void testExecuteStep_AskFiltersYes() {
        Map<String, Object> context = new HashMap<>();
        context.put("step", "ask_filters");

        StepResult result = webSearchCommand.executeStep(new String[] {}, context, "yes");

        assertThat(result).isNotNull();
        assertThat(context.get("step")).isEqualTo("get_filters");
    }

    @Test
    public void testExecuteStep_AskFiltersNo() {
        Map<String, Object> context = new HashMap<>();
        context.put("step", "ask_filters");
        context.put("query", "test");
        context.put("allowed", List.of());
        context.put("blocked", List.of());
        context.put("maxResults", 5);

        webSearchCommand.executeStep(new String[] {}, context, "no");

        assertThat(searched).as("declining the filters goes straight to the search")
                            .containsExactly("test");
        assertThat(context.get("summary")).isEqualTo(SUMMARY);
    }

    @Test
    public void testGetDescription() {
        assertThat(webSearchCommand.getDescription()).isEqualTo("Search the web and summarize what comes back");
    }

    @Test
    public void testGetUsage() {
        assertThat(webSearchCommand.getUsage()).contains("websearch");
    }

    @Test
    public void testSupportsIterativeExecution() {
        assertThat(webSearchCommand.supportsIterativeExecution(new String[] {})).isTrue();
        assertThat(webSearchCommand.supportsIterativeExecution(new String[] {"query"})).isTrue();
    }

    @Test
    public void testGetInitialPrompt_NoArgs() {
        String prompt = webSearchCommand.getInitialPrompt(new String[] {});
        assertThat(prompt).contains("user wants to search");
    }

    @Test
    public void testGetInitialPrompt_WithArgs() {
        String prompt = webSearchCommand.getInitialPrompt(new String[] {"test"});
        assertThat(prompt).isNull();
    }

    @Test
    public void testCall_WithFields() throws Exception {
        // Use reflection to set fields
        java.lang.reflect.Field queryPartsField = WebSearchCommand.class.getDeclaredField("queryParts");
        queryPartsField.setAccessible(true);
        queryPartsField.set(webSearchCommand, new String[] {"test"});

        java.lang.reflect.Field numResultsField = WebSearchCommand.class.getDeclaredField("numResults");
        numResultsField.setAccessible(true);
        numResultsField.set(webSearchCommand, 3);

        Integer result = webSearchCommand.call();

        assertThat(result).isZero();
        assertThat(searched).containsExactly("test");
        assertThat(outputCapture.getAllOutput()).contains(SUMMARY);
    }
}