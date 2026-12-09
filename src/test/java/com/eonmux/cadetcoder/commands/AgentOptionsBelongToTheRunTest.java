package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.harness.loop.RunResult;
import com.eonmux.cadetcoder.harness.loop.RunStatus;
import com.eonmux.cadetcoder.harness.run.RunOutcome;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import picocli.CommandLine;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code -t}, {@code -m}, {@code -v} and {@code -y} were given for, and how long they last.
 *
 * <p>The argument vector is parsed twice, in two different places, and the two disagreed.
 * {@code execute} consumed the options into the command's own fields and handed the executor only
 * the remaining task tokens; {@code executeStep} then parsed that stripped vector a second time,
 * found no options in it, and put the defaults into the run context -- and the context is what the
 * run is actually governed by. So {@code -m 5} did not stop the agent after five steps, {@code -t 30}
 * did not stop it after thirty seconds, and {@code -v} showed nothing. The same is true of the step
 * budget {@code WorkerPool} gives each worker, which it passes as {@code -m}.</p>
 *
 * <p>What the first parse did do was write those fields, on the single instance the registry keeps
 * for the whole session. Nothing put them back, so the budget one invocation was given was still
 * there for the next one -- including {@code -y}, whose leak means an agent nobody consented to
 * running skips the question and starts work.</p>
 */
public class AgentOptionsBelongToTheRunTest {

    /** Where the harness double says each run kept its record. */
    @Rule
    public final TemporaryFolder records = new TemporaryFolder();

    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        outputCapture = new TestOutputCapture();
        outputCapture.startCapture();
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
    }

    /**
     * An agent whose harness is a double that says every run it is handed finished.
     *
     * <p>No run here needs a model: one without {@code -y} stops to ask whether to proceed, and one
     * with it is handed to the double -- both after its options have become the run's.</p>
     */
    private AgentCommand agentWhoseRunsAllFinish() {
        TestServices services = TestServices.create();
        RunOutcome   finished = new RunOutcome(
                new RunResult(RunStatus.DONE, 1, 0, 1, 0, "the imports are tidy"),
                new RunRecord(records.getRoot().toPath()));
        return new AgentCommand(services.registry(), services.harness(),
                                (request, binding) -> finished);
    }

    /**
     * The context the run is governed by, as the steps the agent takes in-process leave it.
     *
     * <p>The {@code initial} step reads the whole invocation into the context before any other step
     * is taken, so whichever step the run stops at, what its options came to is there.</p>
     *
     * @param agent the agent to run
     * @param args  the invocation
     * @return the run's context
     */
    private static Map<String, Object> runContext(AgentCommand agent, String... args) {
        return agent.executeStep(args, new HashMap<>(), null).getContext();
    }

    @Test
    public void theStepBudgetOnTheCommandLineGovernsTheRun() {
        Map<String, Object> run = runContext(agentWhoseRunsAllFinish(),
                                             "-m", "5", "tidy", "the", "imports");

        assertThat(run.get("maxStepCount"))
                .as("the run the user asked for is one that stops after five steps")
                .isEqualTo(5);
    }

    @Test
    public void theTimeBudgetOnTheCommandLineGovernsTheRun() {
        Map<String, Object> run = runContext(agentWhoseRunsAllFinish(),
                                             "-t", "30", "tidy", "the", "imports");

        assertThat(run.get("timeoutSec")).isEqualTo(30);
    }

    @Test
    public void verboseOnTheCommandLineGovernsTheRun() {
        Map<String, Object> run = runContext(agentWhoseRunsAllFinish(), "-v", "tidy", "the", "imports");

        assertThat(run.get("verboseMode")).isEqualTo(true);
    }

    @Test
    public void theTaskIsWhatIsLeftWhenTheOptionsAreTakenOut() {
        Map<String, Object> run = runContext(agentWhoseRunsAllFinish(),
                                             "-m", "5", "tidy", "the", "imports", "-v", "-y");

        assertThat(run.get("task"))
                .as("an option is not part of the task the model is asked to do")
                .isEqualTo("tidy the imports");
    }

    /** The inline form the shell accepts everywhere else. */
    @Test
    public void theInlineFormOfAnOptionGovernsTheRunToo() {
        Map<String, Object> run = runContext(agentWhoseRunsAllFinish(),
                                             "--max-steps=7", "tidy", "the", "imports");

        assertThat(run.get("maxStepCount")).isEqualTo(7);
        assertThat(run.get("task")).isEqualTo("tidy the imports");
    }

    /**
     * The first invocation goes through the whole command, which is where what one invocation was
     * given could be kept for the next; the second is read where its options become the run's.
     */
    @Test
    public void whatOneInvocationWasGivenIsNotAppliedToTheNext() {
        AgentCommand agent = agentWhoseRunsAllFinish();

        agent.execute(new String[] {"-m", "5", "-t", "30", "-v", "-y", "tidy", "the", "imports"});
        Map<String, Object> run = runContext(agent, "write", "the", "release", "notes");

        assertThat(run.get("maxStepCount"))
                .as("nobody asked this run to stop after five steps")
                .isEqualTo(AgentOptions.UNLIMITED);
        assertThat(run.get("timeoutSec")).isEqualTo(AgentOptions.UNLIMITED);
        assertThat(run.get("verboseMode")).isEqualTo(false);
        assertThat(run.get("preconfirmed"))
                .as("consent given for one task is not consent for the next")
                .isEqualTo(false);
    }

    /**
     * The general form: a run is given its options, it does not take them.
     *
     * <p>The {@code @Option} fields are picocli's binding for {@link AgentCommand#call()} and nothing
     * else. A run that writes them is a run whose settings outlive it, which is the whole of the
     * defect above however many options there come to be.</p>
     */
    @Test
    public void aRunLeavesTheCommandsOptionFieldsAsItFoundThem() throws Exception {
        AgentCommand agent = agentWhoseRunsAllFinish();
        Map<String, Object> before = optionFields(agent);

        agent.execute(new String[] {"-m", "5", "-t", "30", "-v", "-y", "tidy", "the", "imports"});

        assertThat(optionFields(agent)).isEqualTo(before);
    }

    private static Map<String, Object> optionFields(AgentCommand agent) throws Exception {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Field field : AgentCommand.class.getDeclaredFields()) {
            if (field.isAnnotationPresent(CommandLine.Option.class)) {
                field.setAccessible(true);
                values.put(field.getName(), field.get(agent));
            }
        }
        assertThat(values).as("the options this test is about").isNotEmpty();
        return values;
    }
}
