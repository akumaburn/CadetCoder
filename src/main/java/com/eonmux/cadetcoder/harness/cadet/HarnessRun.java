package com.eonmux.cadetcoder.harness.cadet;

import com.eonmux.cadetcoder.commands.CommandRegistry;
import com.eonmux.cadetcoder.commands.HarnessSettings;
import com.eonmux.cadetcoder.commands.QueuedMessages;
import com.eonmux.cadetcoder.commands.TranscriptCompactor;
import com.eonmux.cadetcoder.harness.budget.Budget;
import com.eonmux.cadetcoder.harness.commit.CommitPolicy;
import com.eonmux.cadetcoder.harness.env.Environment;
import com.eonmux.cadetcoder.harness.loop.Harness;
import com.eonmux.cadetcoder.harness.loop.HarnessLimits;
import com.eonmux.cadetcoder.harness.loop.Oversight;
import com.eonmux.cadetcoder.harness.loop.Reasoner;
import com.eonmux.cadetcoder.harness.loop.RunResult;
import com.eonmux.cadetcoder.harness.loop.RunStop;
import com.eonmux.cadetcoder.harness.loop.RunWatch;
import com.eonmux.cadetcoder.harness.run.RunOutcome;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.harness.run.RunRequest;
import com.eonmux.cadetcoder.harness.run.RunSummary;
import com.eonmux.cadetcoder.harness.tools.ToolSession;

import java.time.Clock;
import java.util.List;
import java.util.function.Consumer;

/**
 * Everything a run needs that does not change from one run to the next, and the one call that starts
 * one.
 *
 * <h2>What is bound to what</h2>
 *
 * <p>The world is {@link CommandEnvironment} -- this project's files, acted on through this tool's
 * own command registry, so an action the agent commits is a command a person could have typed. The
 * record is a {@link RunRecord} inside the project but outside what the agent observes. The thinking
 * is whatever reasoners were supplied. The gate is {@link CommitPolicy#standard()}, which is the one
 * decision here that is deliberately not the caller's: it is the bound on what the agent may do to
 * somebody's repository, and an agent that could widen it would have no gate at all.</p>
 *
 * <h2>Why the run is built per request rather than held</h2>
 *
 * <p>A ledger, a budget and a commit gate are all about one episode. Reusing them across runs would
 * carry the first run's spend and the first run's hash chain into the second, so the second could not
 * be certified and would appear to have started with its allowance already part spent. What is held
 * here is only what is genuinely the same every time: where commands come from, who thinks, who is
 * watching, and how the run can be taken back.</p>
 */
public final class HarnessRun {

    private final CommandRegistry commands;
    private final HarnessSettings settings;
    private final List<Reasoner>  reasoners;
    /** Who watches a run and how it is called off; what is said into it is added per run. */
    private final Oversight       oversight;

    /** Where the messages the person sends while a run goes on come from. */
    private final QueuedMessages.Conversation conversation;

    /** Who is told where a run keeps its record, before the run starts. */
    private final Consumer<RunRecord> recordKept;

    /**
     * @param commands  what the agent acts through
     * @param settings  the settings each run is held to
     * @param reasoners who does the thinking, weakest first
     * @param oversight who watches it happen and whether whoever started it still wants it; the
     *                  signals it names are replaced by the run's own
     */
    public HarnessRun(CommandRegistry commands, HarnessSettings settings, List<Reasoner> reasoners,
                      Oversight oversight) {
        this(commands, settings, reasoners, oversight, QueuedMessages.Conversation.NONE,
             record -> { });
    }

    private HarnessRun(CommandRegistry commands, HarnessSettings settings, List<Reasoner> reasoners,
                       Oversight oversight, QueuedMessages.Conversation conversation,
                       Consumer<RunRecord> recordKept) {
        given(conversation, "a run needs somewhere to hear the person from");
        given(recordKept, "a run needs someone to tell where its record is");
        String unequipped = "a run needs commands to act through, settings, a watch and a way to "
                            + "be called off";
        given(commands, unequipped);
        given(settings, unequipped);
        given(oversight, unequipped);
        if (reasoners == null || reasoners.isEmpty()) {
            throw new IllegalArgumentException("a run needs at least one reasoner to think with");
        }
        this.commands     = commands;
        this.settings     = settings;
        this.reasoners    = List.copyOf(reasoners);
        this.oversight    = oversight;
        this.conversation = conversation;
        this.recordKept   = recordKept;
    }

    /** Refuses a run built without something it cannot go without, saying which. */
    private static void given(Object part, String reason) {
        if (part == null) {
            throw new IllegalArgumentException(reason);
        }
    }

    /**
     * The same run, told what the person sends while it goes on.
     *
     * @param conversation where the messages come from
     * @return a run that puts each one in front of the agent before its next round
     */
    public HarnessRun hearing(QueuedMessages.Conversation conversation) {
        return new HarnessRun(commands, settings, reasoners, oversight, conversation, recordKept);
    }

    /**
     * The same run, which says where it keeps its record before it starts.
     *
     * <p>A run that ends on an exception, such as a model request that failed or was interrupted,
     * never makes the {@link RunOutcome} that names its record. The record still holds what the run
     * did before then, and a resume needs it, so whoever starts the run is told where it is first.</p>
     *
     * @param recordKept told where the record is
     * @return the run
     */
    public HarnessRun tellingWhereItKeepsItsRecord(Consumer<RunRecord> recordKept) {
        return new HarnessRun(commands, settings, reasoners, oversight, conversation, recordKept);
    }

    /**
     * A run driven by whichever model this tool is connected to -- and, once it stops getting
     * anywhere, by whatever {@code ai.escalateTo} names -- watched from the terminal, that stops
     * when the thread driving it is interrupted.
     *
     * @param commands what the agent acts through
     * @param settings the settings the run is held to
     * @param watch    how the terminal shows the run
     * @return the run
     */
    public static HarnessRun standard(CommandRegistry commands, HarnessSettings settings,
                                      RunWatch watch) {
        return new HarnessRun(commands, settings,
                              Reasoners.configured(settings.ai(),
                                                   settings.conversation().model().completions()),
                              Oversight.watchedBy(watch).stoppedWhen(RunStop.whenThreadInterrupted()));
    }

    /**
     * The driver's limits, with compaction at the size the chat loop's transcript is folded at.
     *
     * <p>Taken from the configured model's window. A stronger reasoner a run escalates to is
     * reached through the same provider, and its window is not looked up apart.</p>
     *
     * @param settings the settings the run is held to
     * @return the limits
     */
    static HarnessLimits limits(HarnessSettings settings) {
        return HarnessLimits.standard().withCompactionTokens(
                TranscriptCompactor.triggerTokens(settings.conversation().model(),
                                                  settings.compaction()));
    }

    /**
     * Runs one task to whatever end it reaches.
     *
     * @param request what was asked for
     * @return what it came to, and where the evidence for that is
     */
    public RunOutcome on(RunRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("there is no run without something to run");
        }
        Clock      clock   = settings.conversation().clock();
        RunRecord  record  = RunRecord.under(request.project(), clock);
        RunSummary summary = RunSummary.beginning(request, clock);
        record.describe(summary);
        Environment world   = new CommandEnvironment(commands, request, settings.world());
        ToolSession session = ToolSession.open(world, record.directory(),
                                               new Budget(request.limits(), clock,
                                                          settings.conversation().ticker()),
                                               CommitPolicy.standard());
        recordKept.accept(record);
        CadetSignals signals = new CadetSignals(request.task(), conversation,
                                                 settings.conversation().model(),
                                                 settings.background().notices());
        RunResult result = new Harness(session, reasoners, limits(settings),
                                       oversight.hearing(signals)).run();
        record.describe(summary.completed(result, clock));
        return new RunOutcome(result, record);
    }
}
