package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * After a stand-in path is replaced by one this conversation found, everything that follows the run
 * speaks of the path that ran.
 *
 * <p>The model proposes {@code read Foo.java}; no {@code ./Foo.java} exists, but an earlier step
 * found the file elsewhere, so that file is read. The next prompt has to name the file that was
 * read, or the model reasons about a path that never ran, and recovery after a failure has to start
 * from the action that actually failed.</p>
 */
public class TheModelIsToldWhatRanTest {

    /** A file this project really has, under a name the working directory does not hold. */
    private static final String NAME  = "PlaceholderPath.java";
    private static final String FOUND =
            "src/main/java/com/eonmux/cadetcoder/util/PlaceholderPath.java";

    private ChatCommand       chat;
    private TestOutputCapture output;

    @Before
    public void setUp() {
        assertThat(Files.exists(Path.of(NAME))).as("the bare name must not exist as written")
                                               .isFalse();
        assertThat(Files.exists(Path.of(FOUND))).as("the found file must exist").isTrue();
        TestServices services = TestServices.create();
        services.settings().getUi().setColorEnabled(false);
        chat   = services.command(ChatCommand.class);
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    /** Runs one proposed action as the chat loop does, in a conversation that found the file. */
    private StepResult run(String... arguments) {
        ChatContext context = new ChatContext();
        context.setUserRequest("show me the placeholder rules");
        context.rememberFoundFile(NAME, FOUND);
        context.setCurrentAction(new AIAction("read", arguments, "to see the rules"));
        context.setStep("execute_single_action");
        return chat.executeStep(new String[0], context.toMap(), null);
    }

    @Test
    public void theNextPromptNamesThePathThatWasRead() {
        StepResult result = run(NAME);

        assertThat(output.getAllOutput())
                .contains("Substituting '" + NAME + "' with '" + FOUND + "'");
        assertThat(result.getNextPrompt())
                .contains("I just executed 'read " + FOUND + "'")
                .doesNotContain("'read " + NAME + "'");
        assertThat(result.getOutput()).startsWith("Command executed: read " + FOUND);
    }

    @Test
    public void aFailureIsReportedAndRecoveredFromAsTheActionThatRan() {
        StepResult result = run(NAME, "-o", "999999");

        assertThat(result.getNextPrompt()).contains("Command: read " + FOUND + " -o 999999");
        AIAction failed = ChatContext.fromMap(result.getContext(), chat).getFailedAction();
        assertThat(failed.arguments()).containsExactly(FOUND, "-o", "999999");
    }
}
