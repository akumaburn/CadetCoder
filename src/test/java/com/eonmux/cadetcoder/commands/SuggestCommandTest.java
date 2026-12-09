package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ExitCode;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

public class SuggestCommandTest {

    @Rule
    public TemporaryFolder tempFolder = new ProjectFolder();

    private SuggestCommand    suggestCommand;
    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        suggestCommand = suggestCommandAnsweredBy(StubbedProvider.answering("No suggestions."));
        outputCapture  = new TestOutputCapture();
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

    /** A suggest command over services of its own, whose every request {@code model} answers. */
    private static SuggestCommand suggestCommandAnsweredBy(StubbedProvider model) {
        return new SuggestCommand(TestServices.answeredBy(model).tasks());
    }

    @Test
    public void testSuggestCommand_ImprovementsSuccess() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("UserService.java").toPath();
        String code = "public class UserService {\n" +
                      "    public void saveUser(String name, int age) {\n" +
                      "        System.out.println(name + \" \" + age);\n" +
                      "    }\n" +
                      "}";
        Files.writeString(testFile, code);

        // The model's reply for the generate_suggestions step
        String mockSuggestions = "Suggested improvements:\n" +
                                 "1. Add validation for name (null/empty check)\n" +
                                 "2. Add age validation (must be positive)\n" +
                                 "3. Use logging framework instead of System.out\n" +
                                 "4. Return a result object or boolean to indicate success";
        StubbedProvider model = StubbedProvider.answering(mockSuggestions);
        suggestCommand = suggestCommandAnsweredBy(model);

        // Execute command
        int exitCode = suggestCommand.execute(new String[] {"improvements", testFile.toString()});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Generating improvements suggestions for");
        assertThat(output).contains("AI Suggestions:");
        assertThat(output).contains("validation");

        // Verify AI was called once (generate_suggestions only in non-interactive mode)
        assertThat(model.asked()).hasSize(1);
    }

    @Test
    public void testSuggestCommand_TestsSuccess() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("Calculator.java").toPath();
        String code = "public class Calculator {\n" +
                      "    public int divide(int a, int b) {\n" +
                      "        return a / b;\n" +
                      "    }\n" +
                      "}";
        Files.writeString(testFile, code);

        // The model's reply for iterative execution
        String mockSuggestions = "Suggested test cases:\n" +
                                 "1. Test normal division: divide(10, 2) = 5\n" +
                                 "2. Test division by zero: should throw ArithmeticException\n" +
                                 "3. Test negative numbers: divide(-10, 2) = -5\n" +
                                 "4. Test zero dividend: divide(0, 5) = 0";
        StubbedProvider model = StubbedProvider.answering(mockSuggestions);
        suggestCommand = suggestCommandAnsweredBy(model);

        // Execute command
        int exitCode = suggestCommand.execute(new String[] {"tests", testFile.toString()});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Generating tests suggestions for");
        assertThat(output).contains("AI Suggestions:");
        assertThat(output).contains("division by zero");

        // Verify AI was called once
        assertThat(model.asked()).hasSize(1);
    }

    @Test
    public void testSuggestCommand_RefactoringSuccess() throws Exception {
        // Create test file
        Path testFile = tempFolder.newFile("LegacyCode.java").toPath();
        String code = "public class LegacyCode {\n" +
                      "    public String process(String s) {\n" +
                      "        if (s != null) {\n" +
                      "            if (s.length() > 0) {\n" +
                      "                return s.toUpperCase();\n" +
                      "            }\n" +
                      "        }\n" +
                      "        return null;\n" +
                      "    }\n" +
                      "}";
        Files.writeString(testFile, code);

        // The model's reply for iterative execution
        String mockSuggestions = "Refactoring suggestions:\n" +
                                 "1. Replace nested if with single condition using &&\n" +
                                 "2. Use Optional to handle null cases\n" +
                                 "3. Consider using StringUtils.isNotBlank()\n" +
                                 "4. Return empty string instead of null";
        StubbedProvider model = StubbedProvider.answering(mockSuggestions);
        suggestCommand = suggestCommandAnsweredBy(model);

        // Execute command
        int exitCode = suggestCommand.execute(new String[] {"refactoring", testFile.toString()});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Generating refactoring suggestions for");
        assertThat(output).contains("AI Suggestions:");
        assertThat(output).contains("Optional");

        // Verify AI was called once
        assertThat(model.asked()).hasSize(1);
    }

    @Test
    public void testSuggestCommand_FileNotFound() {
        // A "no" to the search prompt
        suggestCommand = suggestCommandAnsweredBy(StubbedProvider.answering("no"));

        // Execute command with non-existent file
        int exitCode = suggestCommand.execute(new String[] {"improvements", "/non/existent/file.java"});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("File not found");
    }

    @Test
    public void testSuggestCommand_NoArguments() {
        // The model declines every question, so the run is never given what it lacks
        suggestCommand = suggestCommandAnsweredBy(StubbedProvider.answering("no"));

        // Execute command without arguments
        int exitCode = suggestCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("No suggestion type specified");
    }

    @Test
    public void testSuggestCommand_MissingFile() {
        // The model declines every question, so the run is never given what it lacks
        suggestCommand = suggestCommandAnsweredBy(StubbedProvider.answering("no"));

        // Execute command with only suggestion type
        int exitCode = suggestCommand.execute(new String[] {"improvements"});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Suggestion type: improvements");
    }

    @Test
    public void testSuggestCommand_EmptyFile() throws Exception {
        // Create empty test file
        Path testFile = tempFolder.newFile("Empty.java").toPath();
        Files.writeString(testFile, "");

        // Execute command - empty file is handled directly without AI
        int exitCode = suggestCommand.execute(new String[] {"improvements", testFile.toString()});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("The file is empty - no suggestions possible");
    }

    @Test
    public void testSuggestCommand_PathLikeFirstArgRejected() throws Exception {
        // A caller following an outdated "suggest <filepath>" signature passes a path
        // as arg-0. This must fail clearly instead of treating the path as a type.
        Path testFile = tempFolder.newFile("Service.java").toPath();
        Files.writeString(testFile, "public class Service {}");

        StubbedProvider model = StubbedProvider.answering("Some suggestions");
        suggestCommand = suggestCommandAnsweredBy(model);

        int exitCode = suggestCommand.execute(new String[] {testFile.toString()});

        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("looks like a file path");
        assertThat(output).contains("improvements, tests, refactoring, documentation, performance");

        // The AI must never be invoked when arg-0 fails type validation.
        assertThat(model.asked()).isEmpty();
    }

    @Test
    public void testSuggestCommand_InvalidTypeRejected() {
        StubbedProvider model = StubbedProvider.answering("Some suggestions");
        suggestCommand = suggestCommandAnsweredBy(model);

        int exitCode = suggestCommand.execute(new String[] {"bananas", "SomeFile.java"});

        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Invalid suggestion type: 'bananas'");
        assertThat(model.asked()).isEmpty();
    }

    @Test
    public void testSuggestCommand_TypeIsCaseInsensitive() throws Exception {
        Path testFile = tempFolder.newFile("CaseService.java").toPath();
        Files.writeString(testFile, "public class CaseService {}");

        StubbedProvider model = StubbedProvider.answering("Some suggestions");
        suggestCommand = suggestCommandAnsweredBy(model);

        // Mixed-case type should normalize to a valid lowercase type.
        int exitCode = suggestCommand.execute(new String[] {"Improvements", testFile.toString()});

        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Generating improvements suggestions for");
        assertThat(model.asked()).hasSize(1);
    }

    @Test
    public void aSuggestionTakenBackAsksTheModelNothing() throws Exception {
        Path testFile = tempFolder.newFile("StoppedService.java").toPath();
        Files.writeString(testFile, "public class StoppedService {}");

        StubbedProvider model = StubbedProvider.answering("Some suggestions");
        suggestCommand = suggestCommandAnsweredBy(model);
        CommandRegistry.InterruptionContext stop = new CommandRegistry.InterruptionContext();
        stop.setInterrupted(true);
        suggestCommand.setInterruptionContext(stop);

        int exitCode = suggestCommand.execute(new String[] {"improvements", testFile.toString()});

        assertThat(exitCode).isEqualTo(ExitCode.INTERRUPTED);
        assertThat(model.asked()).isEmpty();
        assertThat(outputCapture.getStdout()).doesNotContain("AI Suggestions:");
    }

    @Test
    public void testGetDescription() {
        assertThat(suggestCommand.getDescription())
                .isEqualTo("Suggest tests, refactors or improvements for a file");
    }

    @Test
    public void testGetUsage() {
        assertThat(suggestCommand.getUsage())
                .isEqualTo("suggest <improvements|tests|refactoring|documentation|performance> [filepath]");
    }
}