package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class IndexCommandTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private final ContextEngine engine = mock(ContextEngine.class);
    private IndexCommand      indexCommand;
    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        indexCommand  = new IndexCommand(TestServices.create().services().failures(), () -> engine);
        outputCapture = new TestOutputCapture();
        outputCapture.startCapture();
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
    }

    @Test
    public void testIndexCommand_Success() throws Exception {
        when(engine.reindex()).thenReturn(new ContextEngine.ReindexSummary(3, 0, 0));

        // Execute command
        int exitCode = indexCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Code index updated").contains("3 files indexed");

        // Exactly one scan for one command: the engine's constructor used to run its own.
        verify(engine, times(1)).reindex();
    }

    @Test
    public void testIndexCommand_WithArguments() throws Exception {
        when(engine.reindex()).thenReturn(new ContextEngine.ReindexSummary(0, 5, 0));

        // A single existing path argument triggers a (full) reindex.
        int exitCode = indexCommand.execute(new String[] {"."});

        // Verify - should still work
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Code index updated").contains("all unchanged");

        verify(engine, times(1)).reindex();
    }

    @Test
    public void testIndexCommand_ReindexFailure() throws Exception {
        // Setup mock to throw exception
        doThrow(new IllegalStateException("Index error")).when(engine).reindex();

        // Execute command
        int exitCode = indexCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Index error");
    }

    @Test
    public void testIndexCommand_IOException() throws Exception {
        // Setup mock to throw IOException
        doThrow(new java.io.IOException("Failed to write index")).when(engine).reindex();

        // Execute command
        int exitCode = indexCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Failed to write index");
    }

    @Test
    public void anIndexThatHadToBeRebuiltIsMentionedOnce() throws Exception {
        when(engine.wasIndexRebuilt()).thenReturn(true);
        when(engine.reindex()).thenReturn(new ContextEngine.ReindexSummary(2, 0, 0));

        assertThat(indexCommand.execute(new String[] {})).isEqualTo(0);

        assertThat(outputCapture.getAllOutput())
                .contains("could not be read")
                .contains("rebuilt from scratch");
    }

    @Test
    public void testGetDescription() {
        assertThat(indexCommand.getDescription())
                .isEqualTo("Rebuild the searchable index of the project's files");
    }

    @Test
    public void testGetUsage() {
        assertThat(indexCommand.getUsage())
                .isEqualTo("index [path]");
    }
}