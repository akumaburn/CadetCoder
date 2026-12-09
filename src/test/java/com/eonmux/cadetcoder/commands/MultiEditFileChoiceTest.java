package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code multiedit} steps that settle which file is edited.
 */
public class MultiEditFileChoiceTest {

    @Rule
    public TemporaryFolder project = new ProjectFolder();

    private TestOutputCapture output;

    @Before
    public void captureOutput() {
        output = new TestOutputCapture();
    }

    @After
    public void restoreOutput() {
        output.restore();
    }

    @Test
    public void aFileIsPickedByItsNumber() {
        Map<String, Object> context = offering(Path.of("/p/One.java"), Path.of("/p/Two.java"));

        IterativeCommand.StepResult result = multiEdit().executeStep(new String[0], context, "2");

        assertThat(context.get("filePath")).isEqualTo(Path.of("/p/Two.java").toString());
        assertThat(result.getOutput()).isEqualTo("File selected: Two.java");
        assertThat(context.get("step")).isEqualTo("get_edit_request");
    }

    @Test
    public void aFileIsPickedByTheEndOfItsPath() {
        Map<String, Object> context = offering(Path.of("/p/One.java"), Path.of("/p/Two.java"));

        multiEdit().executeStep(new String[0], context, "One.java");

        assertThat(context.get("filePath")).isEqualTo(Path.of("/p/One.java").toString());
    }

    @Test
    public void aNumberOutsideTheListIsAskedAgain() {
        Map<String, Object> context = offering(Path.of("/p/One.java"), Path.of("/p/Two.java"));

        IterativeCommand.StepResult result = multiEdit().executeStep(new String[0], context, "3");

        assertThat(result.getOutput()).isEqualTo("Invalid selection: 3");
        assertThat(context).doesNotContainKey("filePath");
    }

    @Test
    public void aSelectionWithNothingOfferedFails() {
        Map<String, Object> context = new HashMap<>();
        context.put("step", "select_file");

        IterativeCommand.StepResult result = multiEdit().executeStep(new String[0], context, "1");

        assertThat(result.getOutput()).isEqualTo("Error: No matching files available for selection");
    }

    @Test
    public void aNamedFileIsFoundInTheWorkingDirectory() throws IOException {
        Path file = project.getRoot().toPath().resolve("Widget.java");
        Files.writeString(file, "class Widget {}");
        Map<String, Object> context = new HashMap<>();
        context.put("step", "get_file");

        IterativeCommand.StepResult result = multiEdit().executeStep(new String[0], context, "Widget.java");

        assertThat(context.get("filePath")).isEqualTo(file.toString());
        assertThat(result.getOutput()).isEqualTo("File found: Widget.java");
    }

    @Test
    public void aNamedFileThatIsNotThereOffersASearch() {
        Map<String, Object> context = new HashMap<>();
        context.put("step", "get_file");

        IterativeCommand.StepResult result = multiEdit().executeStep(new String[0], context, "Absent.java");

        assertThat(context.get("step")).isEqualTo("search_file");
        assertThat(result.getNextPrompt()).contains("'Absent.java' was not found");
    }

    private static Map<String, Object> offering(Path... files) {
        Map<String, Object> context = new HashMap<>();
        context.put("step", "select_file");
        context.put("args", new String[] {"pattern"});
        context.put("matchingFiles", List.of(files));
        return context;
    }

    /** A multiedit command of a run in the test's project folder. */
    private static MultiEditCommand multiEdit() {
        return TestServices.create().command(MultiEditCommand.class);
    }
}
