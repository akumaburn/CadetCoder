package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class PromptCommandTest {

    /** When the prompts this test customises are saved. */
    private static final Instant SAVED = Instant.parse("2026-03-01T09:15:30Z");

    @Rule
    public TemporaryFolder tempFolder = new ProjectFolder();
    private PromptTemplateEngine engine;
    private PromptCommand        command;
    private TestOutputCapture    outputCapture;

    @Before
    public void setUp() {
        engine        = mock(PromptTemplateEngine.class);
        command       = new PromptCommand(TestServices.create().services().safeguards().rules(),
                                          engine, TestClock.at(SAVED));
        outputCapture = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        outputCapture.restore();
    }

    @Test
    public void testGetDescription() {
        assertThat(command.getDescription()).isEqualTo("Show or edit the system prompts the AI is sent");
    }

    @Test
    public void testGetUsage() {
        assertThat(command.getUsage()).contains("prompt [list|show|edit|reset|reload]");
    }

    @Test
    public void testListPrompts() {
        Map<String, String> prompts = Map.of(
                "system", "default",
                "chat", "default",
                "debug", "default"
                                            );
        when(engine.listAvailablePrompts()).thenReturn(prompts);

        int result = command.execute(new String[] {"list"});

        assertThat(result).isEqualTo(0);
        String output = outputCapture.getOutput();
        assertThat(output).contains("Available Prompt Templates");
        assertThat(output).contains("system");
        assertThat(output).contains("chat");
        assertThat(output).contains("debug");
    }

    @Test
    public void testShowPrompt() {
        when(engine.getRawPrompt("test-prompt")).thenReturn("Test prompt content");

        int result = command.execute(new String[] {"show", "test-prompt"});

        assertThat(result).isEqualTo(0);
        String output = outputCapture.getOutput();
        assertThat(output).contains("Prompt Template: test-prompt");
        assertThat(output).contains("Test prompt content");
    }

    @Test
    public void testShowPrompt_RejectsPathTraversalName() {
        int result = command.execute(new String[] {"show", "../../etc/passwd"});

        assertThat(result).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Invalid prompt name");
        // The unsafe name must never reach the template loader.
        verify(engine, never()).getRawPrompt(anyString());
    }

    @Test
    public void testShowPrompt_NotFound_Null() {
        when(engine.getRawPrompt("missing")).thenReturn(null);

        int result = command.execute(new String[] {"show", "missing"});

        // prompt-2: a non-existent prompt must report failure, not exit 0.
        assertThat(result).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Prompt not found: missing");
        // A null body must never be printed as the template.
        assertThat(outputCapture.getOutput()).doesNotContain("Prompt Template: missing");
    }

    @Test
    public void testShowPrompt_NotFound_Sentinel() {
        // The engine returns this sentinel (never null) for unknown names.
        when(engine.getRawPrompt("missing"))
                .thenReturn("No template found for prompt: missing");

        int result = command.execute(new String[] {"show", "missing"});

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Prompt not found: missing");
    }

    @Test
    public void testEditPrompt_WithContent() throws Exception {
        int result = command.execute(new String[] {"edit", "test-prompt", "-c", "New content"});

        assertThat(result).isEqualTo(0);
        verify(engine).saveCustomPrompt(eq("test-prompt"), eq("New content"), any());
        assertThat(outputCapture.getOutput()).contains("Prompt 'test-prompt' has been customized");
    }

    @Test
    public void aCustomisedPromptRecordsThatTheUserSavedItAndWhen() throws Exception {
        command.execute(new String[] {"edit", "test-prompt", "-c", "New content"});

        verify(engine).saveCustomPrompt("test-prompt", "New content",
                                        Map.of("source", "user", "created", "2026-03-01T09:15:30Z"));
    }

    @Test
    public void testEditPrompt_WithFile() throws Exception {
        Path contentFile = tempFolder.newFile("prompt.txt").toPath();
        Files.writeString(contentFile, "Content from file");

        int result = command.execute(new String[] {"edit", "test-prompt", "-f", contentFile.toString()});

        assertThat(result).isEqualTo(0);
        verify(engine).saveCustomPrompt(eq("test-prompt"), eq("Content from file"), any());
    }

    @Test
    public void testEditPrompt_NoContent() {
        int result = command.execute(new String[] {"edit", "test-prompt"});

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getStderr()).contains("Please provide content with -c or -f option");
    }

    @Test
    public void testResetPrompt_DeletesViaEngine() throws Exception {
        when(engine.deleteCustomPrompt("test-prompt")).thenReturn(true);

        int result = command.execute(new String[] {"reset", "test-prompt"});

        // prompt-1: reset must delegate to the engine (same dir as list/save),
        // not re-derive the prompts path itself.
        assertThat(result).isEqualTo(0);
        verify(engine).deleteCustomPrompt("test-prompt");
        assertThat(outputCapture.getOutput()).contains("reset to default");
    }

    @Test
    public void testResetPrompt_NoOverride() throws Exception {
        when(engine.deleteCustomPrompt("test-prompt")).thenReturn(false);

        int result = command.execute(new String[] {"reset", "test-prompt"});

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getAllOutput())
                .contains("No user override found for prompt 'test-prompt'");
    }

    @Test
    public void testResetPrompt_RejectsPathTraversalName() throws Exception {
        int result = command.execute(new String[] {"reset", "../../etc/passwd"});

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Invalid prompt name");
        verify(engine, never()).deleteCustomPrompt(anyString());
    }

    @Test
    public void testResetPrompt_DeleteFailureReported() throws Exception {
        when(engine.deleteCustomPrompt("test-prompt"))
                .thenThrow(new java.io.IOException("disk error"));

        int result = command.execute(new String[] {"reset", "test-prompt"});

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getAllOutput())
                .contains("Failed to delete prompt override");
    }

    @Test
    public void testEditPrompt_RejectsTraversalFilePath() throws Exception {
        // prompt-5: -f must be validated by SecurityValidator; a traversal path
        // is rejected before any read and the prompt is never saved.
        int result = command.execute(
                new String[] {"edit", "test-prompt", "-f", "../../etc/passwd"});

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Access to file is not allowed");
        verify(engine, never()).saveCustomPrompt(anyString(), anyString(), any());
    }

    @Test
    public void testEditPrompt_ContentValueLookingLikeOption() throws Exception {
        // prompt-4: a content value that starts with "-" must be taken literally
        // as the value, not treated as another option.
        int result = command.execute(
                new String[] {"edit", "test-prompt", "-c", "--not-a-flag"});

        assertThat(result).isEqualTo(0);
        verify(engine).saveCustomPrompt(eq("test-prompt"), eq("--not-a-flag"), any());
    }

    @Test
    public void testEditPrompt_OptionBeforeName() throws Exception {
        // prompt-4: the prompt name may appear AFTER the option.
        int result = command.execute(
                new String[] {"edit", "-c", "New content", "test-prompt"});

        assertThat(result).isEqualTo(0);
        verify(engine).saveCustomPrompt(eq("test-prompt"), eq("New content"), any());
    }

    @Test
    public void testReloadPrompts() {
        int result = command.execute(new String[] {"reload"});

        assertThat(result).isEqualTo(0);
        verify(engine).clearCache();
        assertThat(outputCapture.getOutput()).contains("Prompt template cache cleared");
    }

    @Test
    public void testUnknownAction() {
        int result = command.execute(new String[] {"unknown"});

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getStderr()).contains("Unknown action: unknown");
        assertThat(outputCapture.getOutput()).contains("Available actions: list, show, edit, reset, reload");
    }

    @Test
    public void testEditPrompt_FileNotFound() {
        // Inside the project, so the refusal is about existence rather than the boundary.
        String missing = tempFolder.getRoot().toPath().resolve("nonexistent/file.txt").toString();
        int    result  = command.execute(new String[] {"edit", "test-prompt", "-f", missing});

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getStderr()).contains("File not found: " + missing);
    }
}