package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What the agent loop repairs on the model's behalf, and what it refuses to guess at.
 *
 * <p>Mending an action means acting on an inference about what the model meant, so the line between
 * a near-certain inference and an invented one is the whole of this class's correctness. It had no
 * test of either side: not that a file found elsewhere in the conversation is substituted, and not
 * that a refused path or an unparseable pattern is left to fail. The second is the one that
 * matters -- a wrong repair runs a command against a file nobody named.</p>
 */
public class OnlyAmistakeWithOneAnswerIsMendedTest {

    private ActionRecovery recovery;
    private ChatContext    context;

    @Before
    public void setUp() {
        recovery = new ActionRecovery(new LoggingCommandSupport() { },
                                      new ProjectTreeWalk(new Configuration().getIndexing()),
                                      new FileSearchMemory(ManualTicker.standing()));
        context  = new ChatContext();
    }

    @Test
    public void onlyAmissingFileOrAwriteWithNoContentIsWorthGuessingAbout() {
        AIAction read = action("read", "Missing.java");

        assertThat(ActionRecovery.isMendable(read, ActionOutcome.FILE_NOT_FOUND, "no such file")).isTrue();
        assertThat(ActionRecovery.isMendable(read, ActionOutcome.VALIDATION, "invalid_arguments_for_read"))
                .isTrue();
        assertThat(ActionRecovery.isMendable(read, ActionOutcome.VALIDATION, "path is outside the project"))
                .isFalse();
        assertThat(ActionRecovery.isMendable(read, ActionOutcome.PERMISSION, "denied")).isFalse();
        assertThat(ActionRecovery.isMendable(null, ActionOutcome.FILE_NOT_FOUND, "x")).isFalse();
        assertThat(ActionRecovery.isMendable(read, null, "x")).isFalse();
    }

    /** A path this conversation has already proved beats one the project's shape merely suggests. */
    @Test
    public void afileThisConversationAlreadyFoundIsTheOneTheActionIsPointedAt() {
        Map<String, String> found = new HashMap<>();
        found.put("Parser.java", "src/main/java/com/example/Parser.java");
        context.setFoundFiles(found);

        AIAction mended = recovery.mended(
                action("read", "Parser.java", "-l", "20"), ActionOutcome.FILE_NOT_FOUND, "no such file", context);

        assertThat(mended).isNotNull();
        assertThat(mended.command()).isEqualTo("read");
        assertThat(mended.arguments()).containsExactly("src/main/java/com/example/Parser.java", "-l", "20");
        assertThat(mended.explanation()).endsWith("(recovered)");
    }

    /** A write that named a path and nothing else meant the empty file it named. */
    @Test
    public void awriteGivenOnlyApathIsGivenTheEmptyContentItMeant() {
        AIAction mended = recovery.mended(
                action("write", "notes.md"), ActionOutcome.VALIDATION, "invalid_arguments_for_write", context);

        assertThat(mended).isNotNull();
        assertThat(mended.arguments()).containsExactly("notes.md", "");
        assertThat(mended.explanation()).endsWith("(fixed args)");
    }

    /** A validation failure reported for one command must not rewrite another. */
    @Test
    public void afailureNamingAnotherCommandIsNotAnInstructionToRewriteThisOne() {
        assertThat(recovery.mended(action("write", "notes.md"),
                                   ActionOutcome.VALIDATION, "invalid_arguments_for_read", context))
                .isNull();
        assertThat(recovery.mended(action("read", "notes.md"),
                                   ActionOutcome.VALIDATION, "invalid_arguments_for_read", context))
                .as("only write has an inferable missing argument")
                .isNull();
        assertThat(recovery.mended(action("write", "notes.md", "already has content"),
                                   ActionOutcome.VALIDATION, "invalid_arguments_for_write", context))
                .as("nothing was missing")
                .isNull();
    }

    @Test
    public void anActionWithNoPathToCorrectIsLeftToFail() {
        assertThat(recovery.mended(action("read"), ActionOutcome.FILE_NOT_FOUND, "x", context)).isNull();
        assertThat(recovery.mended(action("read", ""), ActionOutcome.FILE_NOT_FOUND, "x", context)).isNull();
    }

    /** A mending that breaks is no mending: the action's own failure stands. */
    @Test
    public void aMendingThatBreaksLeavesTheActionToFail() {
        ChatContext breaking = mock(ChatContext.class);
        when(breaking.getFoundFiles()).thenThrow(new IllegalStateException("the conversation is gone"));

        assertThat(recovery.mended(action("read", "Parser.java"), ActionOutcome.FILE_NOT_FOUND,
                                   "no such file", breaking)).isNull();
    }

    private static AIAction action(String command, String... arguments) {
        return new AIAction(command, arguments, "because");
    }
}
