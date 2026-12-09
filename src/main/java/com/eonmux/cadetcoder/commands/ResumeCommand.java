package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.resume.ResumeBriefing;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;

import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Carries on the run the user last interrupted.
 *
 * <h2>What is carried on</h2>
 *
 * <p>An interrupted {@code chat}, {@code agent}, {@code loop}, {@code loopfresh} or
 * {@code workers} run saves where it stopped as the session's resume point; see
 * {@link ResumePoint}. This starts the same command again from there. A chat is shown its request
 * and what it did, and keeps the count of uber mode's questions its work had passed. An agent is
 * started with the same options and told what its record says it did. A loop carries on the pass
 * it was on and runs the passes left. A workers run runs again only the tasks that did not
 * finish.</p>
 *
 * <p>A run that a request failure ends part-way saves a point as well, once it has done some
 * work, so the failure costs no more than the interrupt would. A failure that can clear is
 * retried until it does, so this is a refused key, a bad request, an account limit, or a retry
 * limit set with {@code cadet.llm.maxAttempts}.</p>
 *
 * <h2>When the point is forgotten</h2>
 *
 * <p>When the resumed run ends by itself, whether its work succeeded or failed. A run interrupted
 * again saves a new point in its place. A run cut off from the model saves a new point too, or,
 * when it did nothing, leaves this one for the next attempt. A resume that cannot start, because
 * workers already run or the saved arguments cannot be read, leaves the point as it is.</p>
 *
 * <h2>Why the model is refused</h2>
 *
 * <p>It starts a model run, and a model that asks for it is already inside one; see
 * {@link ModelDispatch}.</p>
 */
@picocli.CommandLine.Command (name = "resume", description = "Carry on the run you last interrupted")
public final class ResumeCommand implements CommandRegistry.InterruptibleCommand {

    /** What may follow {@code resume}: nothing, to carry the point on, or one of its two verbs. */
    private static final Set<String> SUBCOMMANDS = Set.of("", "show", "discard");

    private final ResumableRuns          runs;
    /** The run's session, which holds the point a run saved where it stopped. */
    private final Supplier<SessionStore> sessions;
    /** What the session has going in the background, which a resumed run is told about. */
    private final BackgroundWork         background;
    /** The zone the interruption's time is written in. */
    private final Clock                  clock;

    private CommandRegistry.InterruptionContext interruptionContext;

    /**
     * @param runs       makes the command each kind of resumed run runs in
     * @param sessions   the run's session, which holds the point a run saved where it stopped
     * @param background the session's timers, jobs and workers: the point's timers are set again
     *                   among them, and a resumed run is told which of its jobs and workers remain
     * @param clock      the zone the interruption's time is written in
     */
    public ResumeCommand(ResumableRuns runs, Supplier<SessionStore> sessions,
                         BackgroundWork background, Clock clock) {
        this.runs       = Objects.requireNonNull(runs, "runs");
        this.sessions   = Objects.requireNonNull(sessions, "sessions");
        this.background = Objects.requireNonNull(background, "background");
        this.clock      = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Override
    public boolean shouldInterrupt() {
        return CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext);
    }


    @Override
    public int execute(String[] args) {
        String asked = args == null || args.length == 0 ? "" : args[0].trim().toLowerCase(Locale.ROOT);
        if (asked.equals("-h") || asked.equals("--help")) {
            OutputFormatter.println(CommandUsage.render(getUsage()));
            return 0;
        }
        if (!SUBCOMMANDS.contains(asked)) {
            OutputFormatter.printError("There is no `" + CommandUsage.prefix() + "resume " + args[0]
                                       + "`.");
            OutputFormatter.printInfo("Usage:\n" + CommandUsage.render(getUsage()));
            return 1;
        }
        Optional<ResumePoint> saved = sessions.get().getResumePoint();
        if (saved.isEmpty()) {
            OutputFormatter.printInfo("Nothing to resume. When you interrupt a chat, agent, loop or "
                                      + "workers run, it saves where it stopped, and "
                                      + CommandUsage.render("resume") + " carries it on.");
            return 1;
        }
        return act(asked, saved.get());
    }

    /**
     * Does what was asked with the saved point.
     *
     * @param asked the subcommand: empty to carry the point on, {@code show} or {@code discard}
     * @param point where the run stopped
     * @return the exit code
     */
    private int act(String asked, ResumePoint point) {
        if (asked.equals("show")) {
            ResumePointReport.show(point, clock);
            return 0;
        }
        if (asked.equals("discard")) {
            sessions.get().clearResumePoint();
            OutputFormatter.printSuccess("Forgot the interrupted " + ResumePointReport.about(point) + ".");
            return 0;
        }
        if (!point.isHere()) {
            OutputFormatter.printError("The interrupted " + ResumePointReport.about(point) + " worked in "
                                       + point.project() + ". Start CadetCoder there to resume it.");
            return 1;
        }
        Optional<String> refused = ResumeRefusal.of(point, background.workers());
        if (refused.isPresent()) {
            OutputFormatter.printError(refused.get());
            return 1;
        }
        return carryOn(point);
    }

    /**
     * Starts the interrupted run again from where it stopped.
     *
     * @param point where it stopped
     * @return the resumed run's exit code
     */
    private int carryOn(ResumePoint point) {
        OutputFormatter.printHeader("Resuming the " + ResumePointReport.about(point));
        OutputFormatter.printInfo("Interrupted " + ResumePointReport.when(point, clock) + ".");
        String briefing = ResumeBriefing.restore(point, background);
        // The timers are set in this process now, so a second attempt does not set them twice.
        sessions.get().setResumePoint(
                point.withTimers(ResumePoint.Timer.inSession(background.timers())));

        int result = run(point, briefing);

        if (result == ExitCode.INTERRUPTED || result == ExitCode.UNREACHABLE) {
            // Interrupted, the run saved a new point in place of this one. Unreachable, it did
            // nothing that replaces it.
            return result;
        }
        sessions.get().clearResumePoint();
        return result;
    }

    private int run(ResumePoint point, String briefing) {
        return switch (point.kind()) {
            case ResumePoint.CHAT -> resumeChat(point, briefing);
            case ResumePoint.AGENT -> resumeAgent(point, briefing);
            case ResumePoint.LOOP, ResumePoint.LOOPFRESH -> resumeLoop(point, briefing);
            default -> resumeWorkers(point, briefing);
        };
    }

    private int resumeChat(ResumePoint point, String briefing) {
        ChatCommand chat = runs.chats().get();
        chat.setInterruptionContext(interruptionContext);
        return chat.resume(point.chat(), briefing);
    }

    private int resumeAgent(ResumePoint point, String briefing) {
        AgentCommand agent = runs.agents().get();
        agent.setInterruptionContext(interruptionContext);
        return agent.resume(point.agent(), point.arguments(), briefing);
    }

    private int resumeLoop(ResumePoint point, String briefing) {
        LoopCommand loop = runs.loops().apply(point.kind());
        loop.setInterruptionContext(interruptionContext);
        return loop.resume(point.loop(), point.arguments(), briefing);
    }

    private int resumeWorkers(ResumePoint point, String briefing) {
        WorkersCommand run = runs.workers().get();
        run.setInterruptionContext(interruptionContext);
        return run.resume(point.workers(), point.arguments(), briefing);
    }

    @Override
    public String getUsage() {
        return "resume             carry on the run you last interrupted\n"
             + "resume show        say what would be carried on\n"
             + "resume discard     forget it\n"
             + "  A chat, agent, loop, loopfresh or workers run saves where it stopped when you\n"
             + "  interrupt it, or when the provider stops answering after it did some work. A\n"
             + "  resumed run is shown what it did, a loop carries on the pass it was on, and a\n"
             + "  workers run runs again only the tasks that did not finish.";
    }
}
