package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.PromptBuilder;
import com.eonmux.cadetcoder.config.ConfigManager;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code edit} shows the model, and what it then counts as read.
 *
 * <p><b>The defects</b>: files the model named when asked which ones to edit were put in the
 * edit's list of targets and never in its prompt. And a file counted as read when it was loaded,
 * before anything cut it, so a file the model saw only the start of could be edited as though it
 * had seen all of it.</p>
 */
public class AnEditShowsWhatItCountsAsReadTest {

    @Rule
    public TemporaryFolder project = new ProjectFolder();

    private TestOutputCapture output;
    private int               originalLines;

    @Before
    public void startWithNothingRead() {
        ReadBeforeEdit.forgetEverything();
        originalLines = ConfigManager.getInstance().getConfig().getContext().getMaxLinesPerFile();
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void restore() {
        output.stopCapture();
        ReadBeforeEdit.forgetEverything();
        ConfigManager.getInstance().getConfig().getContext().setMaxLinesPerFile(originalLines);
    }

    @Test
    public void aFileTheModelNamesWhenAskedIsInTheRequestItIsSent() throws IOException {
        file("Parser.java", "class Parser { void parseAll() {} }");
        Map<String, Object> context = contextFor("rename the entry point");
        context.put("step", "identify_files");

        try (StubbedProvider model = StubbedProvider.answering("No change is needed.")) {
            new EditCommand().executeStep(new String[] {"rename the entry point"}, context,
                                          "Parser.java");

            assertThat(model.lastUserPrompt()).contains("class Parser { void parseAll() {} }");
        }
    }

    @Test
    public void aFileShownWholeCountsAsRead() throws IOException {
        Path parser = file("Parser.java", "class Parser { void parseAll() {} }");

        runGenerateChangesFor("tidy Parser.java");

        assertThat(asAmodel(() -> ReadBeforeEdit.reasonNotToChange(parser, "edit"))).isNull();
    }

    @Test
    public void aFileShownInPartDoesNotCountAsRead() throws IOException {
        ConfigManager.getInstance().getConfig().getContext().setMaxLinesPerFile(2);
        Path parser = file("Parser.java", "class Parser {\n  void a() {}\n  void b() {}\n}\n");

        runGenerateChangesFor("tidy Parser.java");

        assertThat(asAmodel(() -> ReadBeforeEdit.reasonNotToChange(parser, "edit")))
                .as("the model saw two of the file's four lines")
                .isNotNull();
    }

    private void runGenerateChangesFor(String request) {
        Map<String, Object> context = contextFor(request);
        PromptBuilder       builder = (PromptBuilder) context.get("promptBuilder");
        context.put(EditCommand.LOADED_FILES,
                    new EditCommand().loadContextFiles(request, builder, project.getRoot().toPath()));
        context.put("step", "generate_changes");
        try (StubbedProvider model = StubbedProvider.answering("No change is needed.")) {
            new EditCommand().executeStep(new String[] {request}, context, null);
        }
    }

    private static Map<String, Object> contextFor(String request) {
        Map<String, Object> context = new HashMap<>();
        context.put("editRequest", request);
        context.put("promptBuilder", new PromptBuilder("edit", "system", "reminder"));
        context.put("fileContent", "SOURCE TREE:\n");
        return context;
    }

    private Path file(String name, String content) throws IOException {
        Path file = project.getRoot().toPath().resolve(name);
        Files.writeString(file, content);
        return file;
    }

    /** Asks as a model would, because a person at a terminal is not held to the rule. */
    private static String asAmodel(java.util.function.Supplier<String> work) {
        String[] held = new String[1];
        ModelDispatch.run("read", () -> {
            held[0] = work.get();
            return 0;
        });
        return held[0];
    }
}
