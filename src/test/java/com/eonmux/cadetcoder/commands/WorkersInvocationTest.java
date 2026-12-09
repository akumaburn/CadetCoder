package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerTask;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the arguments of {@code workers} are read into tasks, a briefing and a step budget.
 */
public class WorkersInvocationTest {

    @Test
    public void eachArgumentThatIsNotAnOptionIsOneWorkersTask() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[] {"review retries", "review the UI"});

        assertThat(invocation.tasks()).containsExactly("review retries", "review the UI");
        assertThat(invocation.refused()).isEmpty();
    }

    @Test
    public void theBriefingIsTheWordAfterItsOptionAndIsNotATask() {
        WorkersInvocation invocation = WorkersInvocation.parse(
                new String[] {"-b", "the net package", "review retries"});

        assertThat(invocation.briefing()).isEqualTo("the net package");
        assertThat(invocation.tasks()).containsExactly("review retries");
    }

    @Test
    public void aPositiveStepBudgetReplacesTheDefault() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[] {"--max-steps", " 30 ", "a task"});

        assertThat(invocation.maxSteps()).isEqualTo(30);
    }

    @Test
    public void aMalformedOrNonPositiveStepBudgetKeepsTheBudgetInForce() {
        assertThat(WorkersInvocation.parse(new String[] {"-m", "many", "a task"}).maxSteps())
                .isEqualTo(WorkersInvocation.DEFAULT_WORKER_STEPS);
        assertThat(WorkersInvocation.parse(new String[] {"-m", "5", "-m", "0", "a task"}).maxSteps())
                .isEqualTo(5);
    }

    @Test
    public void anUnknownOptionIsRefusedRatherThanRunAsATask() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[] {"--brief", "a task"});

        assertThat(invocation.refused()).containsExactly("There is no --brief option for workers.");
        assertThat(invocation.tasks()).containsExactly("a task");
    }

    @Test
    public void anOptionWithNothingAfterItIsRefused() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[] {"a task", "-b"});

        assertThat(invocation.refused()).containsExactly("-b needs a value after it.");
    }

    @Test
    public void blankAndMissingArgumentsAreSkipped() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[] {"  ", null, "a task"});

        assertThat(invocation.tasks()).containsExactly("a task");
        assertThat(invocation.refused()).isEmpty();
    }

    @Test
    public void noTasksIsAProblemForTheTaskCount() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[0]);

        assertThat(invocation.taskCountProblem(8)).hasValueSatisfying(
                problem -> assertThat(problem).startsWith("Give each worker a task"));
    }

    @Test
    public void moreTasksThanARunMayHaveIsAProblemThatSaysHowMany() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[] {"a", "b", "c"});

        assertThat(invocation.taskCountProblem(2))
                .contains("At most 2 workers per run; 3 were asked for.");
        assertThat(invocation.taskCountProblem(3)).isEmpty();
    }

    @Test
    public void workerTasksAreNumberedFromOneAndShareTheBriefing() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[] {"-b", "shared", "a", "b"});

        List<WorkerTask> tasks = invocation.workerTasks();

        assertThat(tasks).containsExactly(new WorkerTask(1, "a", "shared"), new WorkerTask(2, "b", "shared"));
    }

    @Test
    public void theListsItHoldsCannotBeChangedFromOutside() {
        WorkersInvocation invocation = WorkersInvocation.parse(new String[] {"a task"});

        assertThat(invocation.tasks()).isUnmodifiable();
        assertThat(invocation.refused()).isUnmodifiable();
    }
}
