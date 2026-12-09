package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ai.PromptSettings;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ProjectKnowledge;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import com.eonmux.cadetcoder.test.ProjectFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class EditCommandTest {

    @Rule
    public TemporaryFolder tempFolder = new ProjectFolder();

    @Rule
    public TemporaryFolder outside = new TemporaryFolder();

    private final GitIntegration      git        = mock(GitIntegration.class);
    private final ContextEngine       index      = mock(ContextEngine.class);
    /** The repository the project lives in, or {@code null} when it is in none. */
    private GitIntegration            repository;
    private TestServices              services;
    private TestOutputCapture         outputCapture;
    private Path                      testFile;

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

    /**
     * An edit command over services of its own, whose every request to the model {@code model}
     * answers, with auto-commit off and the search index returning no snippets.
     */
    private EditCommand editCommandAnsweredBy(StubbedProvider model) {
        services = TestServices.answeredBy(model);
        services.settings().getGit().setAutoCommitEnabled(false);
        TaskSettings tasks = new TaskSettings(services.conversation(), services.services().safeguards(),
                                              services.services().treeWalk(),
                                              mock(FailureReporter.class));
        ProjectKnowledge project = new ProjectKnowledge(services.services().projectContext(),
                                                        services.services().repositoryContext(),
                                                        () -> index);
        PromptSettings prompts = new PromptSettings(services.model(),
                                                    services.settings().getContext(), project);
        return new EditCommand(tasks, prompts,
                               new AutoCommit(services.settings().getGit(), () -> Optional.ofNullable(repository),
                                              services.clock()),
                               services.reads());
    }

    @Test
    public void testExecute_NoArguments() {
        // Nobody is there to say what to edit, so the run ends before anything is put to the model.
        StubbedProvider model       = StubbedProvider.answering("No change is needed.");
        EditCommand     editCommand = editCommandAnsweredBy(model);

        // Reset output capture just before executing to avoid initialization messages
        outputCapture.reset();

        int result = editCommand.execute(new String[0]);

        assertThat(result).isEqualTo(1);
        // Check both stdout and stderr since error messages go to stderr
        String allOutput = outputCapture.getStdout() + outputCapture.getStderr();
        assertThat(allOutput).contains("No edit request provided");
        assertThat(allOutput).contains("cancelled");
        assertThat(model.asked()).isEmpty();
    }

    @Test
    public void testExecute_NoArgumentsWithUserInput() throws Exception {
        // This test verifies that in non-interactive mode with no arguments, the command fails
        // Create test file
        Path testFile2 = tempFolder.newFile("UserFile.java").toPath();
        Files.write(testFile2, "public class UserFile {}".getBytes());
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering("No change is needed."));

        // Execute without arguments in non-interactive mode
        int result = editCommand.execute(new String[0]);

        // In non-interactive mode with no arguments, command should fail
        assertThat(result).isEqualTo(1);
        // Check both stdout and stderr since error messages go to stderr
        String allOutput = outputCapture.getStdout() + outputCapture.getStderr();
        assertThat(allOutput).contains("No edit request provided");
        assertThat(allOutput).contains("cancelled");
    }

    @Test
    public void testExecute_SimpleEdit() throws Exception {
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

        // Verify
        assertThat(result).isEqualTo(0);
        assertThat(outputCapture.getOutput()).contains("Changes applied successfully");

        // Check file was modified
        String content = Files.readString(testFile);
        assertThat(content).contains("System.out.println(\"Hello, World!\");");
    }

    @Test
    public void testExecute_SearchReplaceBlock_appliesTargetedEditWithoutCorruption() throws Exception {
        // A COMPLIANT response in the format the system prompt demands. Previously this
        // wrote the marker lines verbatim and discarded the rest of the file.
        String aiResponse = "File: " + testFile.toString() + "\n```java\n" +
                            "<<<<<<< SEARCH\n" +
                            "    public void test() {}\n" +
                            "=======\n" +
                            "    public void test() {\n" +
                            "        System.out.println(\"Hello, World!\");\n" +
                            "    }\n" +
                            ">>>>>>> REPLACE\n" +
                            "```";
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering(aiResponse));

        int result = editCommand.execute(new String[] {"add hello world to test method"});

        assertThat(result).isEqualTo(0);
        String content = Files.readString(testFile);
        // The targeted change is applied ...
        assertThat(content).contains("System.out.println(\"Hello, World!\");");
        // ... the surrounding original content is preserved ...
        assertThat(content).contains("public class TestClass {");
        assertThat(content.trim()).endsWith("}");
        // ... and the SEARCH/REPLACE scaffolding is NOT persisted into the file.
        assertThat(content).doesNotContain("<<<<<<<")
                           .doesNotContain("=======")
                           .doesNotContain("REPLACE");
    }

    @Test
    public void testExecute_SearchReplaceBlock_searchNotFound_leavesFileUnchanged() throws Exception {
        // SEARCH text that does not exist in the file: the edit must fail and the file
        // must be left exactly as-is rather than partially/incorrectly rewritten.
        String aiResponse = "File: " + testFile.toString() + "\n```java\n" +
                            "<<<<<<< SEARCH\n" +
                            "this text is not in the file\n" +
                            "=======\n" +
                            "replacement\n" +
                            ">>>>>>> REPLACE\n" +
                            "```";
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering(aiResponse));

        String originalContent = Files.readString(testFile);

        int result = editCommand.execute(new String[] {"edit the test method"});

        assertThat(result).isEqualTo(1);
        assertThat(Files.readString(testFile)).isEqualTo(originalContent);
    }

    @Test
    public void testExecute_TruncatedSearchReplaceBlock_doesNotOverwriteFile() throws Exception {
        // A SEARCH block whose REPLACE body contained a nested fence: the outer regex
        // truncates the body at the inner ``` so the >>>>>>> terminator is lost. The
        // truncated marker-laden fragment must NOT be written over the file.
        String aiResponse = "File: " + testFile.toString() + "\n```java\n" +
                            "<<<<<<< SEARCH\n" +
                            "    public void test() {}\n" +
                            "=======\n" +
                            "    // replacement that referenced a nested fence\n" +
                            "```";
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering(aiResponse));

        String originalContent = Files.readString(testFile);

        int result = editCommand.execute(new String[] {"edit the test method"});

        assertThat(result).isEqualTo(1);
        assertThat(Files.readString(testFile)).isEqualTo(originalContent);
        assertThat(outputCapture.getStdout() + outputCapture.getStderr())
                .contains("truncated/malformed SEARCH/REPLACE");
    }

    @Test
    public void testExecute_NoFenceResponse_SkipsWriteAndFails() throws Exception {
        // Plain prose with NO fenced code block: must NOT be written verbatim
        // over any file (that would be a destructive whole-file overwrite).
        String aiResponse = "Sure, I can help. Here is what I would change in your class.";
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering(aiResponse));

        String originalContent = Files.readString(testFile);

        int result = editCommand.execute(new String[] {"edit the test method"});

        // The edit must fail (no fenced block to apply) and leave the file
        // untouched rather than overwriting it with the prose response.
        assertThat(result).isEqualTo(1);
        assertThat(Files.readString(testFile)).isEqualTo(originalContent);
        String allOutput = outputCapture.getStdout() + outputCapture.getStderr();
        assertThat(allOutput).contains("no fenced code block");
    }

    /**
     * An edit leaves the file it edited and nothing else.
     *
     * <p><b>The defect</b>: {@code edit} copied every file it was about to change to a
     * {@code <name>.backup} sibling and never removed it. The copies were not a recovery mechanism
     * -- {@code undo} works through git, which already has the previous contents -- they were litter
     * in the project tree, untracked so a {@code undo --edit} hard reset left them, and picked up by
     * the auto-commit's {@code git add .} so they could be committed as source. {@code write} and
     * {@code multiedit} both keep none; only this one did.</p>
     */
    @Test
    public void testExecute_NoBackupOrTempSiblingLeftBehind() throws Exception {
        // The model's reply
        String aiResponse = "File: " + testFile.toString() + "\n```java\n" +
                            "public class TestClass {\n" +
                            "    // Modified version\n" +
                            "}\n```";
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering(aiResponse));

        // Execute
        int result = editCommand.execute(new String[] {"modify the class"});

        assertThat(result).isEqualTo(0);
        assertThat(Files.readString(testFile)).contains("Modified version");
        Path backupPath = testFile.getParent().resolve(testFile.getFileName() + ".backup");
        assertThat(Files.exists(backupPath)).isFalse();
        try (java.util.stream.Stream<Path> siblings = Files.list(testFile.getParent())) {
            assertThat(siblings.map(path -> path.getFileName().toString()))
                    .as("an edit leaves the file it edited and nothing beside it")
                    .containsExactly(testFile.getFileName().toString());
        }
    }

    @Test
    public void testExecute_MultipleFiles() throws Exception {
        // Create second test file
        Path testFile2 = tempFolder.newFile("TestClass2.java").toPath();
        Files.write(testFile2, "public class TestClass2 {}".getBytes());

        // The model's reply, for both files
        String aiResponse = "File: " + testFile.toString() + "\n```java\n" +
                            "public class TestClass {\n    // Updated\n}\n```\n\n" +
                            "File: " + testFile2 + "\n```java\n" +
                            "public class TestClass2 {\n    // Updated\n}\n```";
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering(aiResponse));

        // Execute
        int result = editCommand.execute(new String[] {"update both classes"});

        // Verify both files were modified
        assertThat(result).isEqualTo(0);
        assertThat(Files.readString(testFile)).contains("// Updated");
        assertThat(Files.readString(testFile2)).contains("// Updated");
    }

    @Test
    public void testExecute_WithGitAutoCommit() throws Exception {
        // The model's reply
        String aiResponse = "File: " + testFile.toString() + "\n```java\n" +
                            "public class TestClass { /* edited */ }\n```";
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering(aiResponse));

        // Git enabled
        services.settings().getGit().setAutoCommitEnabled(true);
        services.settings().getGit().setCommitMessageTemplate("Auto-commit: {changeSummary}");
        repository = git;

        // Execute
        int result = editCommand.execute(new String[] {"edit the class"});

        // Verify git commit was called
        assertThat(result).isEqualTo(0);
        verify(git).commitEverything(startsWith("Auto-commit: updated "));
    }

    @Test
    public void testGetDescription() {
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering("No change is needed."));

        assertThat(editCommand.getDescription()).isEqualTo("Edit files with AI assistance");
    }

    /**
     * A file block the model names outside the project is refused when the edit is applied, and
     * nothing is written there, even when the name climbs out with {@code ..}.
     */
    @Test
    public void aFileTheModelNamesOutsideTheProjectIsNotWritten() throws Exception {
        Path   target  = outside.getRoot().toPath().resolve("sensitive.txt");
        String climbed = tempFolder.getRoot().toPath().relativize(target).toString();
        assertThat(climbed).startsWith("..");
        EditCommand editCommand = editCommandAnsweredBy(
                StubbedProvider.answering("File: " + climbed + "\n```\noverwritten\n```"));

        int result = editCommand.execute(new String[] {"change " + climbed});

        assertThat(result).isEqualTo(1);
        assertThat(target).doesNotExist();
        assertThat(outputCapture.getStdout() + outputCapture.getStderr())
                .contains("No changes were applied");
    }

    @Test
    public void testGetUsage() {
        EditCommand editCommand = editCommandAnsweredBy(StubbedProvider.answering("No change is needed."));

        assertThat(editCommand.getUsage()).contains("edit");
    }
}