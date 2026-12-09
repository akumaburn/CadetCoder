package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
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
 * A {@code multiedit} asked for in words sends the model the file it is to edit.
 *
 * <p><b>The defect</b>: the file was added to a prompt builder that nothing read, and the model
 * was sent only the request. It was asked for {@code OLD:} text that matches the file exactly, and
 * it had never been shown the file.</p>
 */
public class AmultieditInWordsShowsTheModelTheFileTest {

    @Rule
    public TemporaryFolder folder = new ProjectFolder();

    private TestOutputCapture output;

    @Before
    public void quiet() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void restore() {
        output.stopCapture();
    }

    @Test
    public void theModelIsSentTheFileAndTheRequest() throws IOException {
        Path file = folder.getRoot().toPath().resolve("Greeting.java");
        Files.writeString(file, "class Greeting { String text = \"hello there\"; }\n");

        Map<String, Object> context = new HashMap<>();
        String[]            args    = {file.toString(), "make the greeting louder"};
        context.put("step", "prepare_edits");
        context.put("filePath", file.toString());
        context.put("args", args);

        StubbedProvider  model     = StubbedProvider.answering(
                "EDIT_START\nOLD: hello there\nNEW: HELLO THERE\nREPLACE_ALL: false\nEDIT_END");
        MultiEditCommand multiedit = TestServices.answeredBy(model).command(MultiEditCommand.class);
        multiedit.executeStep(args, context, null);

        assertThat(model.lastUserPrompt())
                .contains("make the greeting louder")
                .contains("class Greeting { String text = \"hello there\"; }");
    }
}
