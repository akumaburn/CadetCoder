package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ContextMatch;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class SearchCommandTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private final ContextEngine engine = mock(ContextEngine.class);
    private TestServices      services;
    private SearchCommand     searchCommand;
    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        services      = TestServices.create();
        searchCommand = new SearchCommand(services.conversation(), services.settings().getIndexing(),
                                          services.services().failures(), () -> engine);
        outputCapture = new TestOutputCapture();
        outputCapture.startCapture();
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
    }

    /** One match, as the engine now hands it back: a path and the lines that earned it. */
    private static ContextMatch match(String path, String... lines) {
        List<ContextMatch.Line> numbered = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            numbered.add(new ContextMatch.Line(i + 1, lines[i], true));
        }
        return new ContextMatch(path, 1.0f, numbered, 0);
    }

    @Test
    public void testSearchCommand_FoundResults() throws Exception {
        when(engine.find("findUser")).thenReturn(List.of(
                match("src/UserService.java",
                      "public class UserService {",
                      "    public User findUser(String id) {")));

        // Execute command
        int exitCode = searchCommand.execute(new String[] {"findUser"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("public class UserService");
        assertThat(output).contains("public User findUser");

        // Verify search was called
        verify(engine).find("findUser");
    }

    @Test
    public void testSearchCommand_NoResults() throws Exception {
        // Setup mock to return empty results
        when(engine.find("nonexistent")).thenReturn(Collections.emptyList());

        // Execute command
        int exitCode = searchCommand.execute(new String[] {"nonexistent"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("No relevant snippets found");
    }

    @Test
    public void testSearchCommand_ExceptionHandling() throws Exception {
        // Setup mock to throw exception
        when(engine.find(anyString())).thenThrow(new IOException("Search error"));

        // Execute command
        int exitCode = searchCommand.execute(new String[] {"query"});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Search error");
    }

    /**
     * With no query given the search becomes a dialogue that asks for one, and an answer that
     * names none cancels it.
     *
     * <p>Taken a step at a time: in a run the question goes to the model, which never hands back
     * an empty reply -- a request that gets one fails instead -- so the empty answer is given to the
     * step directly.</p>
     */
    @Test
    public void testSearchCommand_NoArguments() {
        Map<String, Object> context = new HashMap<>();

        IterativeCommand.StepResult asked = searchCommand.executeStep(new String[0], context, null);

        assertThat(asked.isComplete()).isFalse();
        assertThat(asked.getNextPrompt()).contains("What would you like to search for");

        // An empty answer: no query provided, so the search is cancelled
        IterativeCommand.StepResult answered = searchCommand.executeStep(new String[0], context, "");

        assertThat(answered.isComplete()).isTrue();
        assertThat(answered.isError()).isTrue();
        assertThat(answered.getOutput()).contains("No query provided");
        verifyNoInteractions(engine);
    }

    @Test
    public void testSearchCommand_MultipleSnippets() throws Exception {
        when(engine.find("user")).thenReturn(List.of(
                match("src/UserService.java", "public User getUser(String id) {"),
                match("src/UserController.java", "public Response getUserById(String id) {"),
                match("src/UserRepository.java", "User findById(String id);")));

        // Execute command
        int exitCode = searchCommand.execute(new String[] {"user"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("UserService.java");
        assertThat(output).contains("UserController.java");
        assertThat(output).contains("UserRepository.java");
    }

    @Test
    public void testSearchCommand_ResultsVisibleAtMinimalVerbosity() throws Exception {
        // Regression for finding 19: primary search snippets were routed through the
        // verbosity-gated printInfo and thus suppressed at MINIMAL verbosity while the
        // command still reported success. They now use a non-gated channel.
        UiConfig ui = services.settings().getUi();
        int originalVerbosity = ui.getVerbosityLevel();
        try {
            ui.setVerbosityLevel(
                    UiConfig.VERBOSITY.MINIMAL.ordinal());

            when(engine.find("token")).thenReturn(List.of(
                    match("src/Token.java", "SNIPPET_MARKER_VISIBLE")));

            int exitCode = searchCommand.execute(new String[] {"token"});

            assertThat(exitCode).isEqualTo(0);
            assertThat(outputCapture.getAllOutput()).contains("SNIPPET_MARKER_VISIBLE");
        } finally {
            ui.setVerbosityLevel(originalVerbosity);
        }
    }

    @Test
    public void testSearchCommand_PassesThePunctuationStraightThrough() throws Exception {
        // index-search-3: ordinary punctuation must not reach the Lucene parser raw -- and the
        // escaping that stops it belongs to ContextEngine, which is the one place that parses. The
        // command therefore hands over what the user typed, unchanged. Escaping it here as well
        // would turn every backslash the engine's own pass adds into a term of its own.

        String rawQuery = "foo:bar(baz)";
        when(engine.find(rawQuery)).thenReturn(List.of(
                match("src/Foo.java", "match for punctuation query")));

        int exitCode = searchCommand.execute(new String[] {rawQuery});

        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getAllOutput()).contains("match for punctuation query");
        verify(engine).find(rawQuery);
        verify(engine, never())
                .find(org.apache.lucene.queryparser.classic.QueryParser.escape(rawQuery));
    }

    @Test
    public void testGetDescription() {
        assertThat(searchCommand.getDescription())
                .isEqualTo("Find code by meaning, using the project index");
    }

    @Test
    public void testGetUsage() {
        assertThat(searchCommand.getUsage())
                .isEqualTo("search \"<query>\"");
    }
}