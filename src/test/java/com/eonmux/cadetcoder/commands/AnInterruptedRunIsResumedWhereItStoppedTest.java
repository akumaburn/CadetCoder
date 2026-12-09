package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.UberMode;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.harness.loop.RunResult;
import com.eonmux.cadetcoder.harness.loop.RunStatus;
import com.eonmux.cadetcoder.harness.run.RunOutcome;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.harness.run.RunRequest;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.resume.ResumeBriefing;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.test.ModelStandIn;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.InterruptSignal;
import java.util.function.Supplier;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run the user interrupts can be carried on with {@code resume}.
 *
 * <p>Typing "continue" starts a new run that knows nothing of the one before it, and a loop or an
 * uber-mode run holds more than a request: which pass it was on, what the pass had done, and how
 * many of uber mode's closing questions the work had passed. The interrupt saves that as the
 * session's resume point, and {@code resume} starts the same run again from it.</p>
 */
public class AnInterruptedRunIsResumedWhereItStoppedTest {

    /**
     * Who answers: each run a test starts names the stub that answers it, and a resume is answered
     * by a second stub over the same services, whose session holds what the first run saved.
     */
    private final ModelStandIn model    = new ModelStandIn(
            StubbedProvider.failing("this test puts nothing to the model"));
    private final TestServices services = TestServices.answeredBy(model);

    /** When the points a test saves by hand were interrupted. */
    private final TestClock clock = TestClock.standing();

    private static final String LIST_FILES = "ACTION_START\nCOMMAND: ls\nARGS: .\n"
                                             + "REASON: see what is there\nACTION_END";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        InterruptSignal.clear();
    }

    private ResumePoint saved() {
        return services.session().getResumePoint().orElseThrow(
                () -> new AssertionError("the interrupt saved no resume point"));
    }

    private static List<String> userPrompts(StubbedProvider provider) {
        return provider.asked().stream().map(PromptData::getUserPrompt).toList();
    }

    @Test
    public void aChatSavesItsRequestAndWhatItDidWhenItIsInterrupted() {
        model.answerWith(StubbedProvider.interruptedAt(2, LIST_FILES));
        assertThat(chat().execute(new String[] {"tidy the notes"}))
                .isEqualTo(ExitCode.INTERRUPTED);

        ResumePoint point = saved();
        assertThat(point.kind()).isEqualTo(ResumePoint.CHAT);
        assertThat(point.chat().request()).isEqualTo("tidy the notes");
        assertThat(String.join("\n", point.chat().transcript())).contains("Command executed: ls");
        assertThat(point.project()).isEqualTo(System.getProperty("user.dir"));
    }

    @Test
    public void aResumedChatIsShownTheRequestAndTheWorkBeforeTheInterrupt() {
        model.answerWith(StubbedProvider.interruptedAt(2, LIST_FILES));
        chat().execute(new String[] {"tidy the notes"});
        InterruptSignal.clear();

        StubbedProvider resumed =
                model.answerWith(StubbedProvider.answering("SUCCESS: the notes are tidy"));
        assertThat(services.command(ResumeCommand.class).execute(new String[0])).isEqualTo(ExitCode.OK);

        String first = userPrompts(resumed).get(0);
        assertThat(first).contains("tidy the notes")
                         .contains("Command executed: ls")
                         .contains("The user interrupted")
                         .as("an action the interrupt stopped may be run again")
                         .contains(ResumeBriefing.STOPPED_IS_NOT_REFUSED);
        assertThat(userPrompts(resumed)).allMatch(
                prompt -> prompt.contains(ResumeBriefing.STOPPED_IS_NOT_REFUSED));
        assertThat(services.session().getResumePoint())
                .as("a run that was carried on to its end leaves nothing to resume")
                .isEmpty();
    }

    @Test
    public void aResumedChatKeepsTheUberModeQuestionsItHadPassed() {
        services.settings().getAi().setUberMode(true);
        int passed = UberMode.questionCount() - 1;
        services.session().setResumePoint(ResumePoint.chat(
                List.of("tidy the notes"),
                new ResumePoint.Chat("tidy the notes", List.of("System: did some work"),
                                     passed),
                clock));

        model.answerWith(StubbedProvider.answering("SUCCESS: done"));
        assertThat(services.command(ResumeCommand.class).execute(new String[0])).isEqualTo(ExitCode.OK);

        int last = UberMode.questionCount();
        assertThat(output.getOutput())
                .contains("(" + last + " of " + last + ")")
                .doesNotContain("(1 of " + last + ")");
    }

    @Test
    public void aRunInterruptedAgainReplacesTheResumePoint() {
        model.answerWith(StubbedProvider.interruptedAt(2, LIST_FILES));
        chat().execute(new String[] {"tidy the notes"});
        InterruptSignal.clear();

        model.answerWith(StubbedProvider.interruptedAt(1, LIST_FILES));
        assertThat(services.command(ResumeCommand.class).execute(new String[0]))
                .isEqualTo(ExitCode.INTERRUPTED);

        assertThat(saved().chat().request()).isEqualTo("tidy the notes");
        assertThat(String.join("\n", saved().chat().transcript()))
                .as("the work of the first attempt is still there for the next resume")
                .contains("Command executed: ls");
    }

    @Test
    public void aLoopCarriesOnFromTheInterruptedPassWithThePassesLeft() {
        // Pass 1 finishes. Pass 2 runs one action and is interrupted at its next request.
        model.answerWith(StubbedProvider.interruptedAt(3, "SUCCESS: pass one done", LIST_FILES));
        assertThat(services.command(LoopCommand.class).execute(new String[] {"--times=3", "tidy", "up"}))
                .isEqualTo(ExitCode.INTERRUPTED);
        ResumePoint point = saved();
        assertThat(point.kind()).isEqualTo(ResumePoint.LOOP);
        assertThat(point.loop().pass()).isEqualTo(2);
        assertThat(point.loop().times()).isEqualTo(3);
        assertThat(point.loop().interruptedPass()).isNotNull();
        assertThat(point.loop().iterations())
                .as("the iteration the interrupted pass ran is counted")
                .isEqualTo(1);
        InterruptSignal.clear();

        StubbedProvider resumed = model.answerWith(
                StubbedProvider.answering("SUCCESS: finished pass two", "SUCCESS: pass three done"));
        assertThat(services.command(ResumeCommand.class).execute(new String[0])).isEqualTo(ExitCode.OK);

        List<String> prompts = userPrompts(resumed);
        assertThat(prompts).hasSize(2);
        assertThat(prompts.get(0)).contains("pass 2 of 3").contains("Command executed: ls");
        assertThat(prompts.get(1)).contains("pass 3 of 3").contains("finished pass two");
        assertThat(prompts).noneMatch(prompt -> prompt.contains("pass 1 of 3"));
    }

    @Test
    public void aChatCutOffFromTheModelPartWaySavesWhatItDid() {
        model.answerWith(StubbedProvider.refusingAt(2, LIST_FILES));
        assertThat(chat().execute(new String[] {"tidy the notes"}))
                .isEqualTo(ExitCode.UNREACHABLE);

        assertThat(String.join("\n", saved().chat().transcript())).contains("Command executed: ls");
    }

    @Test
    public void aChatCutOffBeforeItDidAnythingLeavesTheEarlierPointAlone() {
        services.session().setResumePoint(ResumePoint.loop(
                ResumePoint.LOOP, List.of("--times=2", "tidy", "up"),
                new ResumePoint.Loop(2, 2, 3, null, null), clock));

        model.answerWith(StubbedProvider.refusingAt(1, "never asked for"));
        assertThat(chat().execute(new String[] {"something else"}))
                .isEqualTo(ExitCode.UNREACHABLE);

        assertThat(saved().kind()).isEqualTo(ResumePoint.LOOP);
    }

    @Test
    public void aResumedLoopCutOffFromTheModelSavesThePassItWasOn() {
        services.session().setResumePoint(ResumePoint.loop(
                ResumePoint.LOOP, List.of("--times=3", "tidy", "up"),
                new ResumePoint.Loop(2, 3, 4, "pass one said this", null), clock));

        model.answerWith(StubbedProvider.refusingAt(2, LIST_FILES));
        assertThat(services.command(ResumeCommand.class).execute(new String[0]))
                .isEqualTo(ExitCode.UNREACHABLE);

        ResumePoint point = saved();
        assertThat(point.loop().pass()).isEqualTo(2);
        assertThat(point.loop().interruptedPass()).isNotNull();
        assertThat(String.join("\n", point.loop().interruptedPass().transcript()))
                .contains("Command executed: ls");
    }

    @Test
    public void secretsInTheRunAreNotSaved() {
        String key = "sk-live0123456789abcdef";
        model.answerWith(StubbedProvider.interruptedAt(2, LIST_FILES));
        chat().execute(new String[] {"deploy with the key " + key});

        ResumePoint point = saved();
        assertThat(point.chat().request()).doesNotContain(key);
        assertThat(point.chat().transcript()).noneMatch(entry -> entry.contains(key));
        assertThat(point.arguments()).noneMatch(argument -> argument.contains(key));
    }

    @Test
    public void aLoopInterruptedBetweenPassesStartsTheNextPass() {
        services.session().setResumePoint(ResumePoint.loop(
                ResumePoint.LOOPFRESH, List.of("--times=2", "tidy", "up"),
                new ResumePoint.Loop(2, 2, 5, "pass one said this", null), clock));

        StubbedProvider resumed =
                model.answerWith(StubbedProvider.answering("SUCCESS: pass two done"));
        assertThat(services.command(ResumeCommand.class).execute(new String[0])).isEqualTo(ExitCode.OK);

        List<String> prompts = userPrompts(resumed);
        assertThat(prompts).hasSize(1);
        assertThat(prompts.get(0)).contains("pass 2 of 2")
                                  .as("loopfresh tells a pass nothing of the last")
                                  .doesNotContain("pass one said this");
    }

    @Test
    public void anAgentIsResumedWithWhatItsRecordSaysItHadDone() throws Exception {
        Path record = folder.newFolder("20260101-000000-abc").toPath();
        Files.writeString(new RunRecord(record).notes(), "The bug is in Parser.readHeader.\n");
        RunOutcome calledOff = new RunOutcome(
                new RunResult(RunStatus.STOPPED, 2, 1, 3, 0, "stopped by the user"),
                new RunRecord(record));

        assertThat(agentAnswering(new AtomicReference<>(), calledOff)
                           .execute(new String[] {"-y", "-m", "9", "fix the parser"}))
                .isEqualTo(ExitCode.INTERRUPTED);
        ResumePoint point = saved();
        assertThat(point.kind()).isEqualTo(ResumePoint.AGENT);
        assertThat(point.agent().record()).isEqualTo(record.toString());

        AtomicReference<RunRequest> asked = new AtomicReference<>();
        RunOutcome finished = new RunOutcome(
                new RunResult(RunStatus.DONE, 1, 1, 2, 0, "fixed"), new RunRecord(record));
        int exit = resumingAgentsIn(() -> agentAnswering(asked, finished)).execute(new String[0]);

        assertThat(exit).isEqualTo(ExitCode.OK);
        assertThat(asked.get().task()).startsWith("fix the parser")
                                      .contains("The bug is in Parser.readHeader.")
                                      .contains("The user interrupted")
                                      .contains(ResumeBriefing.STOPPED_IS_NOT_REFUSED);
        assertThat(asked.get().limits().maxDeliberations())
                .as("the options the run was started with still apply")
                .isEqualTo(9);
    }

    @Test
    public void anAgentInterruptedWhileTheModelAnsweredKeepsItsRecord() throws Exception {
        Path record = folder.newFolder("20260101-000000-cut").toPath();
        AgentCommand agent = new AgentCommand(services.registry(), services.harness(),
                                              (request, binding) -> {
            binding.recordKept().accept(new RunRecord(record));
            InterruptSignal.request();
            throw LLMException.stopped(null, "stub", null, null);
        });

        assertThat(agent.execute(new String[] {"-y", "fix the parser"}))
                .isEqualTo(ExitCode.INTERRUPTED);

        assertThat(saved().agent().record()).isEqualTo(record.toString());
    }

    @Test
    public void anAgentInterruptedAgainKeepsWhatTheFirstRunDid() throws Exception {
        Path first = folder.newFolder("20260101-000000-one").toPath();
        Files.writeString(new RunRecord(first).notes(), "The bug is in Parser.readHeader.\n");
        Path second = folder.newFolder("20260101-000100-two").toPath();
        Files.writeString(new RunRecord(second).notes(), "The fix needs a test for empty headers.\n");
        services.session().setResumePoint(ResumePoint.agent(
                List.of("-y", "fix the parser"),
                new ResumePoint.Agent(first.toString(), List.of(), null, 0), clock));

        RunOutcome calledOff = new RunOutcome(
                new RunResult(RunStatus.STOPPED, 1, 1, 2, 0, "stopped by the user"),
                new RunRecord(second));
        assertThat(resumingAgentsIn(() -> agentAnswering(new AtomicReference<>(), calledOff))
                           .execute(new String[0]))
                .isEqualTo(ExitCode.INTERRUPTED);

        AtomicReference<RunRequest> asked = new AtomicReference<>();
        RunOutcome finished = new RunOutcome(
                new RunResult(RunStatus.DONE, 1, 1, 2, 0, "fixed"), new RunRecord(second));
        resumingAgentsIn(() -> agentAnswering(asked, finished)).execute(new String[0]);

        assertThat(asked.get().task()).contains("The bug is in Parser.readHeader.")
                                      .contains("The fix needs a test for empty headers.");
    }

    @Test
    public void aResumedClassicAgentKeepsTheUberModeQuestionsItHadPassed() {
        services.settings().getAi().setUberMode(true);
        services.session().setResumePoint(ResumePoint.agent(
                List.of("-y", "--classic", "tidy the notes"),
                new ResumePoint.Agent(null, List.of("ls . -> exit 0: notes.md"), null,
                                      UberMode.questionCount() - 1),
                clock));

        model.answerWith(StubbedProvider.answering("TASK COMPLETE: done"));
        services.command(ResumeCommand.class).execute(new String[0]);

        int last = UberMode.questionCount();
        assertThat(output.getOutput())
                .contains("(" + last + " of " + last + ")")
                .doesNotContain("(1 of " + last + ")");
    }

    @Test
    public void thereIsNothingToResumeUntilARunIsInterrupted() {
        assertThat(services.command(ResumeCommand.class).execute(new String[0])).isEqualTo(1);
        assertThat(output.getOutput()).contains("Nothing to resume");
    }

    @Test
    public void aRunFromAnotherProjectIsNotResumedHere() {
        ResumePoint elsewhere = new ResumePoint(ResumePoint.CHAT, "/somewhere/else",
                clock.millis(), ResumePoint.THIS_PROCESS, List.of("tidy"),
                new ResumePoint.Chat("tidy", List.of(), 0), null, null, null, null, null);
        services.session().setResumePoint(elsewhere);

        assertThat(services.command(ResumeCommand.class).execute(new String[0])).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("/somewhere/else");
        assertThat(services.session().getResumePoint())
                .as("it is kept for when CadetCoder runs in that project")
                .isPresent();
    }

    @Test
    public void showSaysWhatWouldBeResumedAndDiscardForgetsIt() {
        services.session().setResumePoint(ResumePoint.chat(List.of("tidy the notes"),
                new ResumePoint.Chat("tidy the notes", List.of(), 0), clock));

        assertThat(services.command(ResumeCommand.class).execute(new String[] {"show"})).isEqualTo(ExitCode.OK);
        assertThat(output.getOutput()).contains("tidy the notes");
        assertThat(services.session().getResumePoint()).isPresent();

        assertThat(services.command(ResumeCommand.class).execute(new String[] {"discard"}))
                .isEqualTo(ExitCode.OK);
        assertThat(services.session().getResumePoint()).isEmpty();
    }

    @Test
    public void aModelCannotResumeARun() {
        assertThat(ModelDispatch.startsALoop("resume")).isTrue();
    }

    private AgentCommand agentAnswering(AtomicReference<RunRequest> asked, RunOutcome answer) {
        return new AgentCommand(services.registry(), services.harness(), (request, binding) -> {
            asked.set(request);
            return answer;
        });
    }

    /** A resume whose agents come from {@code agents}; every other kind of run is the program's own. */
    private ResumeCommand resumingAgentsIn(Supplier<AgentCommand> agents) {
        ResumableRuns standard = services.resumableRuns();
        return new ResumeCommand(new ResumableRuns(standard.chats(), agents, standard.loops(),
                                                   standard.workers()),
                                 services.services().session(), services.background(),
                                 services.clock());
    }

    private ChatCommand chat() {
        return new ChatCommand(services.registry(), services.conversation(), services.actionRules());
    }
}
