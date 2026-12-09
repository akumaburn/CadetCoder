package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ai.PromptBuilder;
import com.eonmux.cadetcoder.test.StubbedProvider;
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
 * That {@code edit} loads the files its request names, and not one file it was told to favour.
 *
 * <p>{@code EditCommand} used to hold {@code if (editReq.contains("README.md"))}, and that was the
 * whole of it: README.md was read into the prompt whole, and a request naming any other file was
 * left to an index search that matches on file contents rather than on file names. The model was
 * then asked to rewrite a file it had not been shown. This test class holds the wiring that
 * replaced it -- every name gets the same treatment, and a request that names nothing loads
 * nothing.</p>
 */
public class EditShowsTheModelTheFilesTheRequestNamesTest {

    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    private final StubbedProvider model    = StubbedProvider.answering("No change is needed.");
    private final TestServices    services = TestServices.answeredBy(model);
    private final EditCommand     edit     = services.command(EditCommand.class);

    @Test
    public void aFileTheRequestNamesIsInThePromptTheModelIsSent() throws IOException {
        file("CONTRIBUTING.md", "Run the tests before opening a pull request.");
        String request = "soften the tone of CONTRIBUTING.md";

        assertThat(promptFor(request)).contains("CONTRIBUTING.md")
                                      .contains("Run the tests before opening a pull request.");
    }

    @Test
    public void readmeGetsNoTreatmentTheOtherFilesDoNotGet() throws IOException {
        file("README.md", "README says this.");
        file("CONTRIBUTING.md", "CONTRIBUTING says this.");

        assertThat(promptFor("say the same thing in README.md and CONTRIBUTING.md"))
                .contains("README says this.")
                .contains("CONTRIBUTING says this.");
    }

    @Test
    public void aFileTheRequestDoesNotNameIsLeftToTheContextSearch() throws IOException {
        file("README.md", "README says this.");

        assertThat(promptFor("make the action parser reject an empty ARGS block"))
                .doesNotContain("README says this.");
    }

    /**
     * The files the builder holds are the files the model is sent.
     *
     * <p><b>The defect</b>: the step that asks the model built a prompt of its own from the request,
     * the search's snippets and the source tree, and never read the builder. The files the request
     * named were loaded, counted as read, and left out of the request.</p>
     */
    @Test
    public void theRequestTheModelIsSentCarriesTheFilesTheRequestNames() throws IOException {
        file("CONTRIBUTING.md", "Run the tests before opening a pull request.");
        String        request = "soften the tone of CONTRIBUTING.md";
        PromptBuilder builder = new PromptBuilder("edit", "system", "reminder", services.prompts());
        edit.loadContextFiles(request, builder, project.getRoot().toPath());

        Map<String, Object> context = new HashMap<>();
        context.put("step", "generate_changes");
        context.put("editRequest", request);
        context.put("promptBuilder", builder);
        context.put("fileContent", "SOURCE TREE:\nCONTRIBUTING.md");

        edit.executeStep(new String[] {request}, context, null);

        assertThat(model.lastUserPrompt())
                .contains(request)
                .contains("Run the tests before opening a pull request.")
                .contains("SOURCE TREE:");
    }

    private String promptFor(String request) {
        PromptBuilder promptBuilder = new PromptBuilder("edit", "system", "reminder", services.prompts());
        edit.loadContextFiles(request, promptBuilder, project.getRoot().toPath());
        return promptBuilder.buildUserPrompt(request);
    }

    private void file(String name, String content) throws IOException {
        Files.writeString(project.getRoot().toPath().resolve(name), content);
    }
}
