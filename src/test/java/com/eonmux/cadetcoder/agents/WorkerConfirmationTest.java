package com.eonmux.cadetcoder.agents;

import com.eonmux.cadetcoder.commands.AgentCommand;
import com.eonmux.cadetcoder.commands.IterativeCommand;
import com.eonmux.cadetcoder.harness.loop.RunResult;
import com.eonmux.cadetcoder.harness.loop.RunStatus;
import com.eonmux.cadetcoder.harness.run.RunOutcome;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.harness.run.RunRequest;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A worker's agent must not stop to ask whether it may run.
 *
 * <p>This is the defect behind the unexplained {@code ? >>>} prompt. {@code AgentCommand} confirms
 * before starting — "I'll help you with: ... Do you want to proceed? (yes/no)" — which is right for
 * someone typing {@code agent} at a shell and impossible for a worker: the question is collected
 * into that worker's own output where nobody sees it, while the bare input prompt reaches the
 * terminal. Several workers then contend for the one input line.</p>
 *
 * <p>Closing that by making workers unable to prompt is only half an answer. The safe default for a
 * confirmation nobody can answer is "no", so the workers would have cancelled themselves instead —
 * quietly, and looking for all the world like they had run. The consent has to come from the caller
 * that already has it.</p>
 */
class WorkerConfirmationTest {

    @TempDir
    Path sandbox;

    private TestServices services;

    /** Keeps this test off the user's real configuration: its services live in the sandbox. */
    @BeforeEach
    void isolateConfiguration() {
        services = TestServices.create(sandbox.resolve(".cadet"));
    }

    /** The argv a worker's agent is started with; private, and its content is the thing under test. */
    private static String[] workerArguments(WorkerTask task, int maxSteps) throws Exception {
        Method method = AgentCommand.class.getDeclaredMethod("workerArguments", WorkerTask.class,
                                                             int.class);
        method.setAccessible(true);
        return (String[]) method.invoke(null, task, maxSteps);
    }

    @Test
    @DisplayName("A worker's agent is started with consent already recorded")
    void workersStartTheirAgentPreconfirmed() throws Exception {
        WorkerTask task = new WorkerTask(1, "review the net package", "");

        assertThat(workerArguments(task, 0)).contains("-y");
        assertThat(workerArguments(task, 12)).contains("-y", "-m", "12");
    }

    @Test
    @DisplayName("Without consent the agent asks, and the question is a real one for the user")
    void anOrdinaryAgentInvocationStillConfirms() {
        Map<String, Object> context = new HashMap<>();
        context.put("step", "confirm_task");
        context.put("task", "review the net package");
        context.put("maxStepCount", 12);

        IterativeCommand.StepResult result =
                services.agent()
                        .executeStep(new String[]{"review the net package"}, context, null);

        assertThat(result.getNextPrompt()).contains("Do you want to proceed? (yes/no)");
        assertThat(result.isComplete()).isFalse();
    }

    @Test
    @DisplayName("With consent recorded the agent answers its own confirmation and moves on")
    void aPreconfirmedAgentDoesNotAsk() {
        // The harness is a double that records the request it is handed and says the run finished.
        // A run reaches it only once its confirmation has been answered yes, so being handed the
        // task is the evidence -- and nothing past the hand-off, which is where the decision under
        // test is already made, needs a model.
        AtomicReference<RunRequest> handedOff = new AtomicReference<>();
        RunOutcome finished = new RunOutcome(
                new RunResult(RunStatus.DONE, 1, 0, 1, 0, "reviewed"),
                new RunRecord(sandbox.resolve("run")));
        AgentCommand agent = new AgentCommand(services.registry(), services.harness(),
                                              (request, binding) -> {
                                                  handedOff.set(request);
                                                  return finished;
                                              });

        Map<String, Object> context = new HashMap<>();
        context.put("step", "confirm_task");
        context.put("task", "review the net package");
        context.put("maxStepCount", 12);
        context.put("preconfirmed", true);

        IterativeCommand.StepResult result =
                agent.executeStep(new String[]{"review the net package"}, context, null);

        // The confirmation was answered on the caller's authority rather than asked into a void.
        assertThat(handedOff.get()).as("the run went past its confirmation").isNotNull();
        assertThat(handedOff.get().task()).isEqualTo("review the net package");
        assertThat(result.getContext().get("step")).isNotEqualTo("confirm_execution");
        assertThat(result.getNextPrompt() == null ? "" : result.getNextPrompt())
                .doesNotContain("Do you want to proceed");
    }

    @Test
    @DisplayName("Answering the confirmation with the safe default cancels — which is why it is not asked")
    void theSafeDefaultForThatConfirmationIsCancellation() {
        // Pins the reason the flag exists. If this ever stops cancelling, the flag is still correct
        // but this test's premise has changed and the comment above it would be wrong.
        Map<String, Object> context = new HashMap<>();
        context.put("step", "confirm_execution");
        context.put("task", "review the net package");
        context.put("maxStepCount", 12);

        IterativeCommand.StepResult result =
                services.agent().executeStep(new String[]{"t"}, context, "no");

        assertThat(result.isComplete()).isTrue();
        assertThat(result.isInterrupted())
                .as("nobody authorised the run, so it never started -- that is not a failed task")
                .isTrue();
        assertThat(result.isError()).isFalse();
        assertThat(result.getOutput()).contains("Agent execution cancelled");
    }

    @Test
    @DisplayName("The -y flag is documented, not just accepted")
    void theFlagIsInTheUsage() {
        String usage = services.agent().getUsage();

        assertThat(usage).contains("-y");
        List<String> mustMention = List.of("--yes", "confirmation");
        assertThat(mustMention).allSatisfy(word -> assertThat(usage).contains(word));
    }
}
