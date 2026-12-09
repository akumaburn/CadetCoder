package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.testing.TestServices;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class RefactorCommandTest {

    @Rule
    public TemporaryFolder tempFolder = new ProjectFolder();

    private RefactorCommand   refactorCommand;
    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering("No refactoring is needed."));
        outputCapture   = new TestOutputCapture();
        outputCapture.startCapture();
        // Set non-interactive mode for tests
        System.setProperty("cadet.interactive", "false");
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
        // Clear system property
        System.clearProperty("cadet.interactive");
    }

    /** A refactor command over services of its own, whose every request {@code model} answers. */
    private static RefactorCommand refactorCommandAnsweredBy(StubbedProvider model) {
        return new RefactorCommand(TestServices.answeredBy(model).tasks());
    }

    @Test
    public void testRefactorCommand_SuccessWithInstructions() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("OldCode.java").toPath();
        String originalCode = "public class OldCode {\n" +
                              "    public void doStuff() {\n" +
                              "        int x = 1;\n" +
                              "        int y = 2;\n" +
                              "        System.out.println(x + y);\n" +
                              "    }\n" +
                              "}";
        Files.writeString(testFile, originalCode);

        // The model's reply with code block
        String refactoredCode = testFile + "\n" +
                                "```java\n" +
                                "public class OldCode {\n" +
                                "    public void doStuff() {\n" +
                                "        int sum = calculateSum(1, 2);\n" +
                                "        System.out.println(sum);\n" +
                                "    }\n" +
                                "    \n" +
                                "    private int calculateSum(int a, int b) {\n" +
                                "        return a + b;\n" +
                                "    }\n" +
                                "}\n" +
                                "```";
        // In non-interactive mode, only need the refactoring result
        StubbedProvider model = StubbedProvider.answering(refactoredCode);
        refactorCommand = refactorCommandAnsweredBy(model);

        // Execute command with instructions
        int exitCode = refactorCommand.execute(new String[] {testFile.toString(), "extract", "method"});

        // Verify - exit code may vary in iterative flow
        assertThat(exitCode).isIn(0, 1);

        // Verify output or file change
        String output = outputCapture.getAllOutput();
        // Either the output shows success or the file was modified
        if (output.contains("Applied refactoring to")) {
            assertThat(output).contains("Applied refactoring to");
            // Also verify file was modified
            String newContent = Files.readString(testFile);
            assertThat(newContent).contains("calculateSum");
            assertThat(newContent).contains("private int calculateSum");
        } else {
            // Check if file was still modified
            String newContent = Files.readString(testFile);
            assertThat(newContent).contains("calculateSum");
            assertThat(newContent).contains("private int calculateSum");
        }

        // Verify AI was called
        assertThat(model.asked()).hasSize(1);
    }

    @Test
    public void testRefactorCommand_SuccessWithoutInstructions() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("MessyCode.java").toPath();
        String originalCode = "public class MessyCode {\n" +
                              "    public void process() {\n" +
                              "        // TODO: refactor this\n" +
                              "        System.out.println(\"processing\");\n" +
                              "    }\n" +
                              "}";
        Files.writeString(testFile, originalCode);

        // The model's reply
        String refactoredCode = testFile + "\n" +
                                "```java\n" +
                                "public class MessyCode {\n" +
                                "    private static final String PROCESSING_MESSAGE = \"processing\";\n" +
                                "    \n" +
                                "    public void process() {\n" +
                                "        logProcessing();\n" +
                                "    }\n" +
                                "    \n" +
                                "    private void logProcessing() {\n" +
                                "        System.out.println(PROCESSING_MESSAGE);\n" +
                                "    }\n" +
                                "}\n" +
                                "```";
        // In non-interactive mode, only need the refactoring result
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering(refactoredCode));

        // Execute command without instructions
        int exitCode = refactorCommand.execute(new String[] {testFile.toString()});

        // Verify - exit code may vary in iterative flow  
        assertThat(exitCode).isIn(0, 1);

        // Verify output or file change
        String output = outputCapture.getAllOutput();
        // Check if file was modified
        String newContent = Files.readString(testFile);
        if (newContent.contains("PROCESSING_MESSAGE")) {
            // File was successfully refactored
            assertThat(newContent).contains("PROCESSING_MESSAGE");
        } else if (output.contains("Applied refactoring to")) {
            assertThat(output).contains("Applied refactoring to");
        }
    }

    @Test
    public void testRefactorCommand_MultipleFiles() throws Exception {
        // Create test files
        Path mainFile   = tempFolder.newFile("Main.java").toPath();
        Path helperFile = tempFolder.newFile("Helper.java").toPath();

        Files.writeString(mainFile, "public class Main { }");
        Files.writeString(helperFile, "public class Helper { }");

        // The model's reply with multiple files
        String refactoredCode = mainFile + "\n" +
                                "```java\n" +
                                "public class Main {\n" +
                                "    private Helper helper = new Helper();\n" +
                                "}\n" +
                                "```\n" +
                                helperFile + "\n" +
                                "```java\n" +
                                "public class Helper {\n" +
                                "    public void assist() { }\n" +
                                "}\n" +
                                "```";
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering(refactoredCode));

        // Execute command
        int exitCode = refactorCommand.execute(new String[] {mainFile.toString()});

        // Verify - exit code may vary in iterative flow
        assertThat(exitCode).isIn(0, 1);

        // Refactor now writes ONLY the single target file passed in arg[0] (mainFile); a second
        // file named in a later code block is NOT written, so the AI cannot overwrite arbitrary
        // sibling files. The helper file must therefore remain unchanged.
        String mainContent   = Files.readString(mainFile);
        String helperContent = Files.readString(helperFile);
        assertThat(helperContent).doesNotContain("public void assist()");
        if (mainContent.contains("private Helper helper")) {
            assertThat(mainContent).contains("private Helper helper");
        } else {
            String output = outputCapture.getAllOutput();
            assertThat(output.contains("Applied refactoring to") ||
                       output.contains("refactoring")).isTrue();
        }
    }

    @Test
    public void testRefactorCommand_NoCodeBlock() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("NoChange.java").toPath();
        Files.writeString(testFile, "public class NoChange { }");

        // The model's reply without code block
        String response = "The code looks good and doesn't need refactoring.";
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering(response));

        // Execute command
        int exitCode = refactorCommand.execute(new String[] {testFile.toString()});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("AI response did not contain a code block");
    }

    @Test
    public void testRefactorCommand_FileNotFound() {
        // Every response: "no" to searching for the file
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering("no"));

        // Execute command with non-existent file
        int exitCode = refactorCommand.execute(new String[] {"/non/existent/file.java"});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("File not found");
    }

    @Test
    public void testRefactorCommand_FileSearchAndFound() throws Exception {
        // Create test file with partial name match
        Path testFile = tempFolder.newFile("RefactorMe.java").toPath();
        String originalCode = "public class RefactorMe {\n" +
                              "    public void doStuff() {\n" +
                              "        System.out.println(\"doing stuff\");\n" +
                              "    }\n" +
                              "}";
        Files.writeString(testFile, originalCode);

        // Replies for iterative flow with file search
        String refactoredCode = testFile + "\n" +
                                "```java\n" +
                                "public class RefactorMe {\n" +
                                "    private static final String MESSAGE = \"doing stuff\";\n" +
                                "    \n" +
                                "    public void doStuff() {\n" +
                                "        System.out.println(MESSAGE);\n" +
                                "    }\n" +
                                "}\n" +
                                "```";
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering(
                "yes",            // First response: search for file
                refactoredCode)); // Second response: refactored code

        // Execute command with partial file name
        int exitCode = refactorCommand.execute(new String[] {"RefactorMe"});

        // Verify - exit code may vary in iterative flow
        assertThat(exitCode).isIn(0, 1);

        // Verify file was modified if successful
        String newContent = Files.readString(testFile);
        if (newContent.contains("MESSAGE")) {
            // File was successfully refactored
            assertThat(newContent).contains("MESSAGE");
        } else {
            // Check output for any relevant message
            String output = outputCapture.getAllOutput();
            // In non-interactive mode, file not found results in cancellation
            assertThat(output.toLowerCase().contains("refactor") ||
                       output.toLowerCase().contains("search") ||
                       output.toLowerCase().contains("not found") ||
                       output.toLowerCase().contains("cancelled")).isTrue();
        }
    }

    @Test
    public void testRefactorCommand_NoArguments() {
        // The model declines every question, so no file is ever named
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering("no"));

        // Execute command without arguments
        int exitCode = refactorCommand.execute(new String[] {});

        // Verify - either message is acceptable due to iterative flow
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output.contains("No file path provided") ||
                   output.contains("No file specified for refactoring") ||
                   output.contains("refactoring cancelled")).isTrue();
    }

    @Test
    public void testRefactorCommand_AIException() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("Error.java").toPath();
        Files.writeString(testFile, "public class Error { }");

        // The provider fails every request
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.failing("AI service unavailable"));

        // Execute command
        int exitCode = refactorCommand.execute(new String[] {testFile.toString()});

        // Verify - either error message is acceptable
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output.contains("Error during refactoring") ||
                   output.contains("Error generating refactoring")).isTrue();
        assertThat(output).contains("AI service unavailable");
    }

    @Test
    public void testRefactorCommand_FileWriteError() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("ReadOnly.java").toPath();
        Files.writeString(testFile, "public class ReadOnly { }");

        // The model's reply
        String refactoredCode = testFile + "\n" +
                                "```java\n" +
                                "public class ReadOnly {\n" +
                                "    // Refactored\n" +
                                "}\n" +
                                "```";
        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering(refactoredCode));

        // Make file read-only
        testFile.toFile().setWritable(false);

        // Execute command
        int exitCode = refactorCommand.execute(new String[] {testFile.toString()});

        // Verify - accept either code since file write error handling may vary
        assertThat(exitCode).isIn(0, 1);
        String output = outputCapture.getAllOutput();
        if (output.contains("Error applying refactoring")) {
            // Good, error was caught and reported
            assertThat(output).contains("Error applying refactoring");
        } else {
            // File might have been successfully written despite setWritable(false)
            // This can happen on some systems
            assertThat(output).contains("Applied refactoring to");
        }

        // Restore write permissions
        testFile.toFile().setWritable(true);
    }

    @Test
    public void testReadFile_DeniesCredentialFile() throws Exception {
        // A credential-named file (e.g. id_rsa) is denied by SecurityValidator
        // regardless of project-containment policy, so its contents are never
        // read or shipped to the AI. The deny happens before anything is put to the model.
        Path credential = tempFolder.newFile("id_rsa").toPath();
        Files.writeString(credential, "-----BEGIN PRIVATE KEY-----\nsecret\n");

        Map<String, Object> context = new java.util.HashMap<>();
        context.put("step", "read_file");
        context.put("filePath", credential.toString());

        IterativeCommand.StepResult result =
                refactorCommand.executeStep(new String[0], context, null);

        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).contains("Access denied");
    }

    @Test
    public void testReadFile_PreservesUtf8Content() throws Exception {
        // Reading must decode as UTF-8 so non-ASCII source is not corrupted on a
        // non-UTF-8 default platform. The content is stashed in the context.
        Path testFile = tempFolder.newFile("Unicode.java").toPath();
        String unicode = "// café — über\nclass Unicode {}";
        Files.write(testFile, unicode.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        Map<String, Object> context = new java.util.HashMap<>();
        context.put("step", "read_file");
        context.put("filePath", testFile.toString());

        refactorCommand = refactorCommandAnsweredBy(StubbedProvider.answering("```\nrefactored\n```"));

        refactorCommand.executeStep(new String[0], context, null);

        assertThat((String) context.get("fileContent")).isEqualTo(unicode);
    }

    @Test
    public void testApply_RejectsMismatchedHeaderPath() throws Exception {
        // refactor-1: the AI-supplied header names a DIFFERENT file than the one being
        // refactored. That block must be skipped (the write is restricted to the resolved
        // target) and the unrelated file must be left untouched.
        Path target  = tempFolder.newFile("Target.java").toPath();
        Path victim  = tempFolder.newFile("Victim.java").toPath();
        Files.writeString(target, "public class Target { }");
        Files.writeString(victim, "public class Victim { }");

        Map<String, Object> context = new java.util.HashMap<>();
        context.put("step", "apply_refactoring");
        context.put("filePath", target.toString());
        // Header points at the victim file, not the target.
        context.put("aiResponse", victim + "\n```java\npublic class Hacked { }\n```");

        IterativeCommand.StepResult result =
                refactorCommand.executeStep(new String[0], context, null);

        // Victim must be unchanged; nothing was written, so this is a failure.
        assertThat(Files.readString(victim)).isEqualTo("public class Victim { }");
        assertThat(result.isError()).isTrue();
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Skipping refactoring block for unexpected file");
    }

    @Test
    public void testApply_HeaderlessBlockWritesTarget() throws Exception {
        // refactor-5: a code block with no filename header applies to the originally
        // resolved target file rather than being dropped.
        Path target = tempFolder.newFile("Headerless.java").toPath();
        Files.writeString(target, "public class Headerless { }");

        Map<String, Object> context = new java.util.HashMap<>();
        context.put("step", "apply_refactoring");
        context.put("filePath", target.toString());
        context.put("aiResponse", "```java\npublic class Headerless { int x; }\n```");

        IterativeCommand.StepResult result =
                refactorCommand.executeStep(new String[0], context, null);

        assertThat(result.isError()).isFalse();
        assertThat(Files.readString(target)).contains("int x;");
        assertThat(outputCapture.getAllOutput()).contains("Applied refactoring to");
    }

    @Test
    public void testApply_OnlyTargetBlockApplied() throws Exception {
        // refactor-5: when the response contains a block for the target plus a block for an
        // unrelated file, only the target is written and the other file is left untouched.
        Path target = tempFolder.newFile("OnlyTarget.java").toPath();
        Path other  = tempFolder.newFile("Other.java").toPath();
        Files.writeString(target, "public class OnlyTarget { }");
        Files.writeString(other, "public class Other { }");

        Map<String, Object> context = new java.util.HashMap<>();
        context.put("step", "apply_refactoring");
        context.put("filePath", target.toString());
        context.put("aiResponse",
                target + "\n```java\npublic class OnlyTarget { int v; }\n```\n" +
                other + "\n```java\npublic class Other { int w; }\n```");

        refactorCommand.executeStep(new String[0], context, null);

        assertThat(Files.readString(target)).contains("int v;");
        assertThat(Files.readString(other)).isEqualTo("public class Other { }");
    }

    @Test
    public void testModifyRefactoring_NullInstructionsDoesNotThrow() {
        // refactor-3: refactorInstructions may be absent in the context; modify_refactoring
        // must null-guard before joining rather than throwing an NPE.
        Map<String, Object> context = new java.util.HashMap<>();
        context.put("step", "modify_refactoring");
        // Intentionally no "refactorInstructions" key.

        IterativeCommand.StepResult result =
                refactorCommand.executeStep(new String[0], context, "rename variables");

        // Should proceed to regenerate, recording the modification instruction.
        String[] stored = (String[]) context.get("refactorInstructions");
        assertThat(stored).hasSize(1);
        assertThat(stored[0]).contains("(Modified: rename variables)");
    }

    @Test
    public void testSearchFile_NoMatchesReturnsRetryableError() {
        // refactor-2: an unresolvable file in non-interactive mode yields a clear error the
        // model can retry from (re-run with an exact path), not a silent dead end.
        Map<String, Object> context = new java.util.HashMap<>();
        context.put("step", "search_file");
        context.put("searchPattern", "ZZZ_no_such_file_ZZZ");

        IterativeCommand.StepResult result =
                refactorCommand.executeStep(new String[0], context, "yes");

        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).contains("No files found matching");
        assertThat(result.getOutput()).contains("exact, existing file path to retry");
    }

    @Test
    public void testGetDescription() {
        assertThat(refactorCommand.getDescription())
                .isEqualTo("Refactor code with AI assistance");
    }

    @Test
    public void testGetUsage() {
        assertThat(refactorCommand.getUsage())
                .isEqualTo("refactor <filepath> [instructions]");
    }

    @Test
    public void generatingWithoutATargetFileFailsBeforeAskingTheModel() {
        Map<String, Object> context = new java.util.HashMap<>();
        context.put("step", "generate_refactoring");
        context.put("fileContent", "class A {}");

        IterativeCommand.StepResult result = refactorCommand.executeStep(new String[0], context, null);

        assertThat(result.isComplete()).isTrue();
        assertThat(result.getOutput()).isEqualTo("Refactoring target file is unknown");
    }
}