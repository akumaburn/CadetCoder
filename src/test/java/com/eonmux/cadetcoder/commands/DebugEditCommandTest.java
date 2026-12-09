package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ai.PromptSettings;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ProjectKnowledge;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.test.StubbedProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import com.eonmux.cadetcoder.test.ProjectFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class DebugEditCommandTest {

    @Rule
    public TemporaryFolder tempFolder = new ProjectFolder();

    @Test
    public void testDebugSimpleEdit() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("TestClass.java").toPath();
        Files.write(testFile, "public class TestClass {}".getBytes());

        // Set non-interactive mode for tests
        System.setProperty("cadet.interactive", "false");
        String aiResponse =
                "File: " + testFile + "\n```java\npublic class TestClass {\n    // Modified\n}\n```";
        TestServices services = TestServices.answeredBy(StubbedProvider.answering(aiResponse));
        services.settings().getGit().setAutoCommitEnabled(false);

        try {
            FailureReporter mockErrorHandler = mock(FailureReporter.class);
            doAnswer(invocation -> {
                Exception e = invocation.getArgument(0);
                System.err.println("FailureReporter caught: " + e);
                e.printStackTrace();
                return null;
            }).when(mockErrorHandler).handleException(any(Exception.class));

            // Mock ContextEngine
            ContextEngine mockContextEngine = mock(ContextEngine.class);
            when(mockContextEngine.searchRelevantSnippets(anyString())).thenReturn(new ArrayList<>());
            ProjectKnowledge project = new ProjectKnowledge(services.services().projectContext(),
                                                            services.services().repositoryContext(),
                                                            () -> mockContextEngine);

            // Execute
            TaskSettings tasks       = new TaskSettings(services.conversation(),
                                                    services.services().safeguards(),
                                                    services.services().treeWalk(), mockErrorHandler);
            EditCommand  editCommand = new EditCommand(
                    tasks, new PromptSettings(services.model(), services.settings().getContext(),
                                              project),
                    services.autoCommit(), services.reads());

            try {
                int result = editCommand.execute(new String[] {"add comment"});
                System.out.println("Result: " + result);

                // Check file was modified
                String content = Files.readString(testFile);
                System.out.println("File content: " + content);

                assertThat(result).isEqualTo(0);
                assertThat(content).contains("// Modified");
            } catch (Exception e) {
                System.err.println("Caught exception during test: " + e);
                e.printStackTrace();
                throw e;
            }
        } finally {
            // Clear system property
            System.clearProperty("cadet.interactive");
        }
    }
}