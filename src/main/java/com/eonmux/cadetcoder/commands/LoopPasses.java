package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.resume.ResumeScope;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.ui.OutputCapture;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.FailureReason;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * The passes of one {@link LoopCommand}, run from where it starts to where it ends.
 *
 * <p>Not thread-safe: one is made for one loop, whose passes are run one at a time on the thread the
 * command runs on.</p>
 */
final class LoopPasses {

    /** How much of an iteration's closing words the next one is told about. */
    private static final int CARRIED_CHARACTERS = 2000;

    private final LoopCommand loop;

    /**
     * @param loop the command whose passes these are: its name, its interruption, its registry and
     *             how it words each pass's request
     */
    LoopPasses(LoopCommand loop) {
        this.loop = loop;
    }

    /**
     * Runs the passes from where {@code from} says to start.
     *
     * <p>An interrupt ends the loop at once and saves where it stopped: the pass it was on, what
     * that pass had done, and what the last finished pass said. A pass cut short is not counted as
     * done, because {@code resume} carries it on.</p>
     *
     * @param options  what the loop was asked for
     * @param args     its arguments, for the resume point
     * @param from     the pass to start at, and what the loop knew there
     * @param briefing what the first pass is told about an interrupt it carries on from, or empty
     * @return the exit code
     */
    int run(LoopCommand.Options options, String[] args, ResumePoint.Loop from, String briefing) {
        Progress progress = new Progress(from.pass() - 1, from.iterations(), from.lastSaid());
        try (ResumeScope scope = ResumeScope.open(loop.session(), loop.background())) {
            LoopRun run = new LoopRun(options, args, scope, from, briefing);
            for (int pass = from.pass(); pass <= options.times(); pass++) {
                PassPosition at = new PassPosition(pass, options.times(), progress.iterations());
                if (loop.shouldInterrupt()) {
                    return stopped(run, at.reached(progress.lastSaid(), null), progress.done());
                }
                OutputFormatter.printSubheader("Pass " + pass + " of " + options.times());
                Pass ran = passAt(run, at, progress.lastSaid());
                ResumePoint.Loop here = at.after(ran.iterations()).reached(
                        progress.lastSaid(), scope.inner().map(ResumePoint::chat).orElse(null));
                if (ran.reachedNoModel()) {
                    return reachedNoModel(run, here, progress.done(), ran.iterations());
                }
                if (ran.interrupted()) {
                    return stopped(run, here, progress.done());
                }
                progress = progress.after(ran);
            }
        }
        return finished(options, progress);
    }

    /**
     * One loop as it runs: what it was asked for, and where it started from.
     *
     * @param options  what the loop was asked for
     * @param args     its arguments, for the resume point
     * @param scope    where a resume point is filed
     * @param from     the pass it started at, and what the loop knew there
     * @param briefing what the first pass is told about an interrupt it carries on from, or empty
     */
    private record LoopRun(LoopCommand.Options options, String[] args, ResumeScope scope, ResumePoint.Loop from,
                           String briefing) {
    }

    /**
     * Which pass is running.
     *
     * @param pass   which pass this is, counting from 1
     * @param of     how many there are
     * @param before how many iterations every earlier pass ran, in total
     */
    private record PassPosition(int pass, int of, int before) {

        /** @return this position with {@code more} iterations counted */
        PassPosition after(int more) {
            return new PassPosition(pass, of, before + more);
        }

        /** @return where the loop stands at this position, for a resume */
        ResumePoint.Loop reached(String lastSaid, ResumePoint.Chat interruptedPass) {
            return new ResumePoint.Loop(pass, of, before, lastSaid, interruptedPass);
        }
    }

    /**
     * What the finished passes came to.
     *
     * @param done       how many passes finished
     * @param iterations how many iterations they ran, in total
     * @param lastSaid   what the last of them ended by saying, or {@code null}
     */
    private record Progress(int done, int iterations, String lastSaid) {

        Progress after(Pass ran) {
            return new Progress(done + 1, iterations + ran.iterations(), ran.said());
        }
    }

    /** The pass at {@code at}: the one an interrupt cut short, carried on, or a new one. */
    private Pass passAt(LoopRun run, PassPosition at, String lastSaid) {
        boolean resumingIt = at.pass() == run.from().pass();
        if (resumingIt && run.from().interruptedPass() != null) {
            return resumedPass(run.from().interruptedPass(), at, run.briefing());
        }
        return onePass(run.options().goal(), at, lastSaid, resumingIt ? run.briefing() : "");
    }

    /** Ends a loop that ran every pass. */
    private int finished(LoopCommand.Options options, Progress progress) {
        OutputFormatter.printSuccess("Finished " + progress.done()
                                     + (progress.done() == 1 ? " pass and " : " passes and ")
                                     + LoopCommand.counted(progress.iterations()) + " at: " + options.goal());
        loop.completeCommandLogging(0);
        return 0;
    }

    /**
     * Ends an interrupted loop, and saves where it stopped.
     *
     * @return the interrupted exit code
     */
    private int stopped(LoopRun run, ResumePoint.Loop where, int done) {
        OutputFormatter.printWarning("Stopped after " + done
                                     + (done == 1 ? " pass, " : " passes, ")
                                     + LoopCommand.counted(where.iterations()) + ".");
        run.scope().stopped(ResumePoint.loop(loop.name(), Arrays.asList(run.args()), where,
                                             loop.session().clock()));
        loop.completeCommandLogging(ExitCode.INTERRUPTED);
        return ExitCode.INTERRUPTED;
    }

    /**
     * Ends a loop whose pass could not reach the model, and saves where it stopped when there is
     * work to carry on.
     *
     * <p>A loop cut off in its first pass, before the pass did anything, has nothing to carry on,
     * and a resume point would only replace an earlier one.</p>
     *
     * @param inPass how many iterations the pass that could not reach the model ran
     * @return the unreachable exit code
     */
    private int reachedNoModel(LoopRun run, ResumePoint.Loop where, int done, int inPass) {
        OutputFormatter.printError(LoopCommand.cutShort(where.pass(), where.times(), done, inPass));
        if (where.pass() > 1 || where.interruptedPass() != null) {
            run.scope().stopped(ResumePoint.loop(loop.name(), Arrays.asList(run.args()), where,
                                                 loop.session().clock()));
        } else {
            OutputFormatter.printInfo("Start the loop again once the provider will answer.");
        }
        loop.completeCommandLogging(ExitCode.UNREACHABLE);
        return ExitCode.UNREACHABLE;
    }

    /**
     * Runs one pass and reports what it ended by saying.
     *
     * <p>The pass's own output is shown as it happens rather than held back until it finishes: a
     * loop is watched, and a hundred silent passes followed by a summary is not something anyone
     * can steer. It is collected as well as shown, because the tail of it is what the next pass is
     * told.</p>
     *
     * @param goal     what the loop is working at
     * @param at       which pass this is
     * @param lastSaid what the previous pass ended by saying, or {@code null} for the first
     * @param briefing what the pass is told about an interrupt it carries on from, or empty
     * @return what this pass ended by saying, how it ended, and how many iterations it ran
     */
    private Pass onePass(String goal, PassPosition at, String lastSaid, String briefing) {
        String asked = loop.request(goal, at.pass(), at.of(), lastSaid);
        if (!briefing.isBlank()) {
            asked += "\n\nThe user interrupted this loop before this pass started, and has now "
                     + "resumed it.\n" + briefing.strip();
        }
        String request = asked;
        return aPass(at, chat -> chat.execute(new String[] {request}));
    }

    /**
     * Carries on the pass an interrupt cut short.
     *
     * @param cut      what the pass had done
     * @param at       which pass it is
     * @param briefing what the pass is told about the interrupt, beyond its own record
     * @return what the pass ended by saying, how it ended, and how many iterations it ran
     */
    private Pass resumedPass(ResumePoint.Chat cut, PassPosition at, String briefing) {
        return aPass(at, chat -> chat.resume(cut, briefing));
    }

    /**
     * Runs one pass's conversation, showing and collecting what it prints.
     *
     * @param runs starts the conversation and answers its exit code
     */
    private Pass aPass(PassPosition at, ToIntFunction<ChatCommand> runs) {
        List<String> said     = new ArrayList<>();
        int[]        exitCode = new int[1];
        int iterations = LoopPass.inPass(at.pass(), at.of(), at.before(),
                () -> exitCode[0] = reportingFailure(at, said, runs));
        return new Pass(tailOf(said), exitCode[0] == ExitCode.UNREACHABLE,
                        exitCode[0] == ExitCode.INTERRUPTED, iterations);
    }

    /**
     * Runs one pass's conversation, collecting what it prints, which costs only that pass when it
     * fails.
     *
     * <p>A pass runs its conversation directly rather than through the registry, so this is the
     * boundary the registry would otherwise be: a failure no part of the pass handled is logged and
     * reported the way the registry reports a command's, the pass ends with exit code 1, and the
     * loop goes on to its next pass.</p>
     *
     * <p>The report is made outside the collection, because it is written for the person: its
     * advice to run again with {@code --debug} means nothing to the model. What the next pass is
     * told instead is the failure's reason, in one line of its own.</p>
     *
     * @param said receives every line the pass printed, and the reason it failed
     */
    private int reportingFailure(PassPosition at, List<String> said,
                                 ToIntFunction<ChatCommand> runs) {
        int[] exitCode = new int[1];
        try {
            OutputCapture.collectAlongside(said::add,
                                           () -> exitCode[0] = runs.applyAsInt(passChat()));
            return exitCode[0];
        } catch (RuntimeException e) {
            DebugLogger.getInstance().error("LoopPasses",
                    "Pass " + at.pass() + " of " + at.of() + " failed", e);
            loop.failures().handleException(e);
            said.add("The pass failed: " + FailureReason.of(e));
            return 1;
        }
    }

    /**
     * The conversation one pass runs in.
     *
     * <p>Bound to this command's own registry, so every pass dispatches through the commands the
     * program started with rather than each building a registry of its own.</p>
     */
    private ChatCommand passChat() {
        return loop.newPassChat();
    }

    /**
     * The closing words of a pass.
     *
     * @param said every line the pass printed
     * @return the last of it, bounded, or {@code null} when it said nothing
     */
    private static String tailOf(List<String> said) {
        StringBuilder tail = new StringBuilder();
        for (int i = said.size() - 1; i >= 0 && tail.length() < CARRIED_CHARACTERS; i--) {
            // The lines arrive without their line breaks, so each is given one back.
            tail.insert(0, said.get(i) + "\n");
        }
        String carried = tail.toString().strip();
        return carried.isEmpty() ? null : carried;
    }

    /**
     * What one pass came to.
     *
     * <h2>Why a pass that reached no model is not a pass</h2>
     *
     * <p>Every pass runs whatever the model says, because the model cannot judge its own finish
     * line -- that is what this command is for. A pass that never opened a request is a different
     * thing entirely: it did nothing, it said nothing, and the next one will do nothing either,
     * because what stopped it is an expired key or an account that has been cut off for the next
     * five hours. Counted as passes, the remaining ninety-eight take a few seconds and end by
     * reporting a hundred passes done at a goal nothing was done to.</p>
     *
     * @param said          what the pass ended by saying, or {@code null}
     * @param reachedNoModel whether the pass ended because no request could be made at all
     * @param interrupted    whether the user interrupted the pass
     * @param iterations     how many turns the pass took, which the loop counts across all of them
     */
    private record Pass(String said, boolean reachedNoModel, boolean interrupted, int iterations) {
    }
}
