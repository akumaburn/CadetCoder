package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * After a stand-in path is replaced by one this conversation found, everything that follows the run
 * speaks of the path that ran, and the loop guard still recognises the stand-in it keeps being
 * asked for.
 *
 * <p>The model proposes {@code read WhatRanFixture.java}; no file of that name is where it was
 * written, but an earlier step found it elsewhere in the project, so that file is read. The next
 * prompt has to name the file that was read, or the model reasons about a path that never ran, and
 * recovery after a failure has to start from the action that actually failed.</p>
 */
public class TheModelIsToldWhatRanTest {

    /** The name the model writes, which names no file where it is written. */
    private static final String NAME = "WhatRanFixture.java";

    @Rule
    public TemporaryFolder project = new ProjectFolder();

    /** Where the conversation found the file: an absolute path in this test's own project. */
    private String            found;
    private ChatCommand       chat;
    private TestOutputCapture output;

    @Before
    public void setUp() throws IOException {
        found = Files.writeString(project.newFolder("src", "found").toPath().resolve(NAME),
                                  "class WhatRanFixture {}").toString();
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

    /** A conversation that has already found the file. */
    private ChatContext aConversationThatFoundTheFile() {
        ChatContext context = new ChatContext();
        context.setUserRequest("show me the fixture");
        context.rememberFoundFile(NAME, found);
        return context;
    }

    /** Runs one proposed action as the chat loop does, and answers the step it came to. */
    private StepResult step(ChatContext context, String... arguments) {
        context.setCurrentAction(new AIAction("read", arguments, "to see the fixture"));
        context.setStep("execute_single_action");
        return chat.executeStep(new String[0], context.toMap(), null);
    }

    @Test
    public void theNextPromptNamesThePathThatWasRead() {
        StepResult result = step(aConversationThatFoundTheFile(), NAME);

        assertThat(output.getAllOutput())
                .contains("Substituting '" + NAME + "' with '" + found + "'");
        assertThat(result.getNextPrompt())
                .contains("I just executed 'read " + found + "'")
                .contains("class WhatRanFixture {}")
                .doesNotContain("'read " + NAME + "'");
        assertThat(result.getOutput()).startsWith("Command executed: read " + found);
    }

    @Test
    public void aFailureIsReportedAndRecoveredFromAsTheActionThatRan() {
        StepResult result = step(aConversationThatFoundTheFile(), NAME, "-o", "999999");

        assertThat(result.getNextPrompt()).contains("Command: read " + found + " -o 999999");
        AIAction failed = ChatContext.fromMap(result.getContext(), chat).getFailedAction();
        assertThat(failed.arguments()).containsExactly(found, "-o", "999999");
    }

    /**
     * The guard judges what the model keeps asking for: the same stand-in, repaired the same way
     * each time, is the same request, and asking it once too often is refused.
     */
    @Test
    public void aStandInProposedOverAndOverIsRefusedAsARepeat() {
        ChatContext context = aConversationThatFoundTheFile();
        StepResult  last    = null;
        for (int proposed = 0; proposed < 3; proposed++) {
            last    = step(context, NAME);
            context = ChatContext.fromMap(last.getContext(), chat);
        }

        assertThat(last.getOutput()).startsWith("Skipped a repeated action");
        assertThat(context.getLoopGuard().observedCount())
                .as("the third proposal never ran")
                .isEqualTo(2);
    }
}
