package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ai.PromptSettings;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ProjectKnowledge;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import com.eonmux.cadetcoder.test.ProjectFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class EditCommandDebugTest {

    @Rule
    public TemporaryFolder tempFolder = new ProjectFolder();

    private TestOutputCapture outputCapture;
    private Path              testFile;

    @Before
    public void setUp() throws Exception {
        outputCapture = new TestOutputCapture();

        // Create test file
        testFile = tempFolder.newFile("TestClass.java").toPath();
        Files.write(testFile, "public class TestClass {\n    public void test() {}\n}".getBytes());

        // Set non-interactive mode for tests
        System.setProperty("cadet.interactive", "false");

        // Reset output capture after any initialization messages
        outputCapture.reset();
    }

    @After
    public void tearDown() {
        outputCapture.restore();
        // Clear system property
        System.clearProperty("cadet.interactive");
    }

    /** An edit command whose requests {@code model} answers. */
    private static EditCommand editCommandAnsweredBy(StubbedProvider model) throws IOException {
        TestServices services = TestServices.answeredBy(model);
        services.settings().getGit().setAutoCommitEnabled(false);
        ContextEngine index = mock(ContextEngine.class);
        when(index.searchRelevantSnippets(anyString())).thenReturn(new ArrayList<>());
        ProjectKnowledge project = new ProjectKnowledge(services.services().projectContext(),
                                                        services.services().repositoryContext(),
                                                        () -> index);
        PromptSettings prompts = new PromptSettings(services.model(),
                                                    services.settings().getContext(), project);
        return new EditCommand(services.tasks(), prompts, services.autoCommit(), services.reads());
    }

    @Test
    public void testDebugSimpleEdit() throws Exception {
        // The model's reply, with the file's new content
        String aiResponse = "File: " + testFile.toString() + "\n```java\n" +
                            "public class TestClass {\n" +
                            "    public void test() {\n" +
                            "        System.out.println(\"Hello, World!\");\n" +
                            "    }\n" +
                            "}\n```";
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering(aiResponse));

        // Execute
        int result = editCommand.execute(new String[] {"add hello world to test method"});

        // Print debug info
        System.err.println("Exit code: " + result);
        System.err.println("All output: " + outputCapture.getAllOutput());

        // Verify
        assertThat(result).isEqualTo(0);
        assertThat(Files.readString(testFile)).contains("System.out.println(\"Hello, World!\");");
    }
}
