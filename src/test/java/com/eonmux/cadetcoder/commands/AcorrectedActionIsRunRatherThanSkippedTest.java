package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.CommandsThatRan;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A model that answers a failed action with a corrected one is allowed to run it.
 *
 * <h2>The defect</h2>
 *
 * <p>When an action failed the model was asked to reply with "retry", "skip" or "stop", and the
 * reply was read as one of those three words or as nothing at all. A model that had read the error
 * and written a different command -- which is the useful answer, and the one the failure prompt now
 * asks for first -- fell through to the default branch. The run reported "Action failed -
 * continuing (response not recognized as retry/skip/stop)", threw the correction away and asked
 * what to do next, so a turn was spent discarding the fix it had just been given.</p>
 *
 * <p>The reply is parsed with the same engine every other turn uses. An action in it re-enters the
 * machine at {@code execute_single_action}, with the retry count cleared, because a different
 * command is a first attempt rather than another go at the one that failed.</p>
 */
public class AcorrectedActionIsRunRatherThanSkippedTest {

    /** What a search for a file skips, as the shipped settings say. */
    private static final ProjectTreeWalk TREE_WALK = new ProjectTreeWalk(new Configuration().getIndexing());

    private ChatCommand     chat;
    private CommandsThatRan ran;

    /** A chat whose actions reach commands that only record that they ran. */
    @Before
    public void aChatWhoseCommandsOnlyRecord() {
        TestServices    services = TestServices.create();
        // One registry for both: each call for one makes a new registry.
        CommandRegistry commands = services.registry();
        ran  = CommandsThatRan.inPlaceOfEvery(commands);
        chat = new ChatCommand(commands, services.conversation(), services.actionRules());
    }

    private static final String CORRECTION =
            "The pattern was wrong. Let me count them with grep instead.\n"
            + "ACTION_START\n"
            + "COMMAND: grep\n"
            + "ARGS: \"<testcase\" --path=target/surefire-reports --count\n"
            + "REASON: count the tests that actually ran\n"
            + "ACTION_END";

    private static ChatContext failedRun() {
        ChatContext context = new ChatContext();
        context.setUserRequest("check the README's test count");
        context.setStep("handle_failure");
        context.setActionRetryCount(2);
        context.setFailedAction(new AIAction(
                "bash", new String[] {"awk 'match($0, /tests=\"[0-9]+\"/)' r.xml"}, "count tests"));
        return context;
    }

    /** What the chat does with a reply to a failure, recovering with a search memory of its own. */
    private ChatFollowUp followUp() {
        return new ChatFollowUp(chat, new ActionRecovery(chat, TREE_WALK, new FileSearchMemory(ManualTicker.standing())));
    }

    @Test
    public void thecorrectedCommandIsWhatTheMachineGoesOnToRun() {
        StepResult result = followUp()
                .afterAFailure(new String[] {"check the README"}, failedRun(), CORRECTION);

        assertThat(ran.lines())
                .as("the correction was run rather than moved on from")
                .containsExactly("grep <testcase --path=target/surefire-reports --count");
        assertThat(result.getOutput()).startsWith("Command executed: grep");
        assertThat(result.getOutput()).doesNotContain("not recognized");
    }

    @Test
    public void adifferentCommandStartsItsOwnRetryCount() {
        // The correction fails in its turn, so the count it carries into the failure is the one
        // it started with rather than one an action that succeeded would have cleared anyway.
        ran.failing("grep");

        StepResult result = followUp()
                .afterAFailure(new String[] {"check the README"}, failedRun(), CORRECTION);

        assertThat(ran.lines()).hasSize(1);
        assertThat(result.getContext().get("step")).isEqualTo("handle_failure");
        assertThat(result.getContext().get("actionRetryCount")).isEqualTo(0);
    }

    @Test
    public void theThreeWordsStillMeanWhatTheyMeant() {
        StepResult stopped = followUp()
                .afterAFailure(new String[] {"check the README"}, failedRun(), "stop");

        assertThat(ran.lines()).as("'stop' runs nothing").isEmpty();
        assertThat(stopped.isError()).isFalse();
        assertThat(stopped.getOutput()).isEqualTo("Execution stopped by user");
    }

    @Test
    public void areplyThatIsNeitherIsStillTheOneThatMovesOn() {
        StepResult moved = followUp()
                .afterAFailure(new String[] {"check the README"}, failedRun(),
                               "I am not sure what happened there.");

        assertThat(ran.lines()).isEmpty();
        assertThat(moved.getOutput()).contains("neither an action nor retry/skip/stop");
    }
}
