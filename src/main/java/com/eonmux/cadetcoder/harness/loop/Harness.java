package com.eonmux.cadetcoder.harness.loop;

import com.eonmux.cadetcoder.harness.Json;
import com.eonmux.cadetcoder.harness.budget.Budget;
import com.eonmux.cadetcoder.harness.budget.BudgetExceededException;
import com.eonmux.cadetcoder.harness.budget.Progress;
import com.eonmux.cadetcoder.harness.budget.Spend;
import com.eonmux.cadetcoder.harness.ledger.Transition;
import com.eonmux.cadetcoder.harness.tools.ToolSession;
import com.eonmux.cadetcoder.harness.tools.Toolbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.eonmux.cadetcoder.harness.loop.WindowedTranscript.BREAK;
import static com.eonmux.cadetcoder.harness.loop.WindowedTranscript.SPEAKING;

/**
 * The loop: observe, deliberate, commit, observe.
 *
 * <h2>Why a deliberation ends at the first thing that happened</h2>
 *
 * <p>Acting is the one moment at which everything the agent believes about where it is becomes a
 * claim about the past. Carrying on inside the same round of thinking means planning the next step
 * against the world as it was before the last one, and a certificate that stopped covering the ledger
 * two steps ago. Ending there costs a round of thinking and buys the next one a true starting
 * point.</p>
 *
 * <h2>Why an allowance that runs out is a result rather than a failure</h2>
 *
 * <p>A run that spends what it was given has finished doing what it could, and everything it
 * established -- the ledger, the models, the beliefs -- is still there and still worth reading. Let
 * out as an exception, that becomes indistinguishable from a crash, and whoever asked for the run is
 * handed nothing to tell them apart.</p>
 *
 * <h2>Why the agent is nudged, and why not forever</h2>
 *
 * <p>A turn that reads and concludes without acting is the failure every agent loop has: it is always
 * cheaper to look once more than to find out. Telling the agent to act usually works. Telling it
 * again and again when it does not is a whole budget spent on encouragement, so a run that will not
 * act is stopped and said to be stuck, which is what it is.</p>
 */
public final class Harness {

    /** What the ledger records as the reason for the reset that starts a run. */
    public static final String INITIAL = "the run began here";

    /** How much of the notes a compacted transcript carries forward. */
    private static final int NOTES_CARRIED = 2_000;

    private static final String BEGIN = "Begin. Where the world is, and where the run stands:";

    /** What a result says when the run was taken back rather than finished. */
    private static final String CALLED_OFF =
            "The run was called off before its next turn. The ledger, the models and the notes "
            + "are as the run left them.";

    private static final String NUDGE =
            SPEAKING + "you ended your turn without acting. Either commit -- a plan against a "
            + "certified model, or a short blind probe -- or reply " + SystemPrompt.DONE
            + " if the work is finished, or " + SystemPrompt.STUCK
            + " with the one question that is blocking you.";

    /** What one round of thinking has done so far. */
    private static final class Round {

        /** Whether anything has happened to the world this round. */
        private boolean acted;

        /** How much of the round's allowance of calls has been spent. */
        private int calls;

        /** How many replies in a row have ended without acting. */
        private int silent;
    }

    private final ToolSession    session;
    private final Toolbox        toolbox;
    private final List<Reasoner> reasoners;
    private final HarnessLimits  limits;
    private final RunWatch       watch;
    private final RunStop        stop;
    private final RunSignals     signals;
    private final WindowedTranscript  context;

    private int     reasonerAt;
    private int     escalations;
    private boolean saidStalled;

    /**
     * Builds a run nobody can call off, for a caller with no operator behind it.
     *
     * @param session   the world, the record, the budget and the gate
     * @param reasoners who does the thinking, weakest first
     * @param limits    what the driver may do between the agent and the world
     * @param watch     whoever is watching it happen
     */
    public Harness(ToolSession session, List<Reasoner> reasoners, HarnessLimits limits,
                   RunWatch watch) {
        this(session, reasoners, limits, Oversight.watchedBy(watch));
    }

    /**
     * Builds a run that whoever started it may take back and speak into.
     *
     * @param session   the world, the record, the budget and the gate
     * @param reasoners who does the thinking, weakest first
     * @param limits    what the driver may do between the agent and the world
     * @param oversight who watches it, whether it is still wanted, and what is said into it
     */
    public Harness(ToolSession session, List<Reasoner> reasoners, HarnessLimits limits,
                   Oversight oversight) {
        if (session == null || limits == null || oversight == null) {
            throw new IllegalArgumentException("a run needs a session, its limits, a watch, a way to"
                                               + " be called off and somewhere to take signals from");
        }
        if (reasoners == null || reasoners.isEmpty()) {
            throw new IllegalArgumentException("a run needs at least one reasoner to think with");
        }
        this.session   = session;
        this.toolbox   = new Toolbox(session);
        this.reasoners = List.copyOf(reasoners);
        this.limits    = limits;
        this.watch     = oversight.watch();
        this.stop      = oversight.stop();
        this.signals   = oversight.signals();
        this.context   = new WindowedTranscript(withStanding(SystemPrompt.render(session.env()),
                                                        signals.standingInstruction()),
                                           limits, watch, this::whereTheRunStands);
    }

    /**
     * The standing instructions, with whatever holds for this particular run on the end.
     *
     * <p>Appended rather than woven in: the prompt's every section is rendered by the part of the
     * harness that enforces it, and something the driver knows nothing about has no business
     * between any two of them. Read last, it also reads as qualifying what the harness has already
     * said, which is what it is.</p>
     *
     * @param prompt   what the harness tells every run
     * @param standing what holds for this one, or empty
     * @return the prompt to think against
     */
    private static String withStanding(String prompt, String standing) {
        return standing == null || standing.isBlank() ? prompt : prompt + BREAK + standing.strip();
    }

    /** A run with the standard limits that nobody is watching. */
    public static Harness of(ToolSession session, Reasoner... reasoners) {
        return new Harness(session, List.of(reasoners), HarnessLimits.standard(), RunWatch.silent());
    }

    /** Everything said so far, which is what a compaction rewrites and a transcript file holds. */
    public Transcript transcript() {
        return context.transcript();
    }

    /**
     * Runs until something ends it.
     *
     * @return what the run came to
     */
    public RunResult run() {
        if (session.ledger().size() == 0) {
            session.gate().reset(INITIAL);
        }
        context.add(Turn.harness(BEGIN + BREAK + toolbox.observation()));
        while (true) {
            Deliberation round;
            try {
                session.budget().checkTime();
                session.budget().deliberate();
                round = deliberate();
            } catch (BudgetExceededException spent) {
                return ended(RunStatus.BUDGET, spent.getMessage());
            }
            if (round.over()) {
                return ended(round.status(), round.text());
            }
            afterDeliberation();
        }
    }

    /**
     * One round of thinking: calls until something happened to the world, a declaration, a
     * refusal to act, or the run being called off.
     *
     * @return why the round ended, and whether that ended the run
     * @throws BudgetExceededException if the run spent what it was allowed part way through
     */
    private Deliberation deliberate() {
        Round                  round = new Round();
        Optional<Deliberation> ended = Optional.empty();
        while (ended.isEmpty()) {
            ended = exchange(round);
        }
        return ended.get();
    }

    /**
     * Asks for one reply and does what it says.
     *
     * @return how the round ends, or empty while it goes on
     */
    private Optional<Deliberation> exchange(Round round) {
        if (stop.called()) {
            return Optional.of(new Deliberation(RunStatus.STOPPED, CALLED_OFF));
        }
        // Asked here as well as between rounds, because a round has no length of its own: a
        // deliberation that keeps reading costs no action and, until the call cap is reached,
        // no further deliberation either. Asked only outside, the one allowance a run cannot
        // help spending is the one it would never be stopped by.
        session.budget().checkTime();
        context.fitBeforeAsking();
        Reasoner        reasoner = reasoner();
        Optional<Reply> replied  = ask(reasoner);
        if (replied.isEmpty()) {
            return Optional.empty();
        }
        return acted(reasoner.name(), heard(replied.get()), round);
    }

    /**
     * Does what a reply said.
     *
     * @param reasoner who said it
     * @param text     what it said
     * @param round    what the round has done so far
     * @return how the round ends, or empty while it goes on
     */
    private Optional<Deliberation> acted(String reasoner, String text, Round round) {
        CallReading reading = CallFormat.read(text);
        watch.thought(reasoner, text, reading.calls());
        if (reading.silent()) {
            round.silent++;
            return saidWithoutActing(text, round);
        }
        // A reply that asked for something is not a turn that ended without acting, so the run
        // of them starts again from here. Counted straight through, a round that read, asked,
        // read and asked would be stopped as stuck over turns that were nothing of the kind,
        // and told it had refused to act a number of times in a row it never did.
        round.silent = 0;
        if (stop.called()) {
            // Thinking is the long part of a round and the part a person is most likely to
            // change their mind during. Asked only before it, a run taken back while the model
            // was answering would still reach the world with what came back.
            return Optional.of(new Deliberation(RunStatus.STOPPED, CALLED_OFF));
        }
        return answered(reading, round);
    }

    /**
     * Puts the transcript to a reasoner.
     *
     * @return the reply, or empty when the request was refused for length and older answers were
     *         given up so that asking again can go differently
     */
    private Optional<Reply> ask(Reasoner reasoner) {
        try {
            return Optional.of(context.ask(reasoner));
        } catch (PromptTooLong tooLong) {
            context.refused(tooLong);
            return Optional.empty();
        }
    }

    /** Charges a reply, puts it in the transcript, and hands back what it said. */
    private String heard(Reply reply) {
        context.measured(reply);
        signals.agentReplied();
        session.budget().chargeTokens(reply.tokensIn(), reply.tokensOut());
        context.add(Turn.agent(reply.text()));
        return reply.text();
    }

    /**
     * Runs what a reply asked for and says whether that ends the round.
     *
     * @return how the round ends, or empty while it goes on
     */
    private Optional<Deliberation> answered(CallReading reading, Round round) {
        int before = session.ledger().size();
        round.calls += answer(reading);
        round.acted  = round.acted || session.ledger().size() > before;

        RunStatus reached = reached(before);
        if (reached.over()) {
            return Optional.of(new Deliberation(reached, ""));
        }
        if (round.acted) {
            return Optional.of(Deliberation.CONTINUES);
        }
        if (round.calls >= limits.maxCallsPerDeliberation()) {
            context.add(Turn.harness(readingRatherThanActing(round.calls)));
            session.budget().deliberate();
            round.calls = 0;
        }
        return Optional.empty();
    }

    /**
     * What a reply that asked for nothing means.
     *
     * @param text  what the agent said
     * @param round what the round has done, including how many replies in a row have now ended
     *              without acting
     * @return how the round ends, or empty when the agent has been nudged and asked again
     */
    private Optional<Deliberation> saidWithoutActing(String text, Round round) {
        RunStatus declared = RunStatus.declared(text);
        if (declared == RunStatus.DONE) {
            // A run says it is finished from inside the same thinking that decided what finished
            // meant, so whoever started it gets to ask once more before that is the end. Nothing is
            // asked unless something outside the run has a question, and the questions run out --
            // see RunSignals -- so this cannot hold a run open.
            String question = signals.questionDone(text);
            if (!question.isBlank()) {
                context.add(Turn.harness(SPEAKING + question));
                return Optional.empty();
            }
        }
        if (declared.over()) {
            return Optional.of(new Deliberation(declared, text.strip()));
        }
        if (round.acted) {
            return Optional.of(Deliberation.CONTINUES);
        }
        if (round.silent > limits.maxSilentReplies()) {
            return Optional.of(new Deliberation(RunStatus.STUCK, refusedToAct(round.silent)));
        }
        context.add(Turn.harness(NUDGE));
        return Optional.empty();
    }

    /**
     * Runs everything one reply asked for, and reports what could not be read.
     *
     * <h2>Why a complaint costs a call</h2>
     *
     * <p>The cap is on turns spent without acting, and a reply the driver could not read is a turn
     * spent exactly as surely as one that read the ledger. Counting only the calls that parsed would
     * let a run that keeps producing malformed calls go round for as long as it has tokens.</p>
     *
     * @param reading what the reply turned out to contain
     * @return how much of the deliberation's allowance it spent
     */
    private int answer(CallReading reading) {
        if (!reading.complaints().isEmpty()) {
            context.add(Turn.harness(SPEAKING + reading.complaint()));
            watch.complained(reading.complaint());
        }
        if (!reading.calls().isEmpty()) {
            List<String> answers = new ArrayList<>(reading.calls().size());
            for (ToolRequest request : reading.calls()) {
                String said = toolbox.dispatch(request.tool(), request.arguments());
                watch.called(request, said);
                answers.add(request.tool() + ": " + said);
            }
            context.add(Turn.answer(String.join(BREAK, answers)));
        }
        return reading.calls().size() + reading.complaints().size();
    }

    /**
     * What the environment said about where the run stands, over everything this reply did.
     *
     * <h2>Why the ledger and not the answer the tool gave</h2>
     *
     * <p>The flags are read off the ledger because a reset is recorded there too, and because the
     * ledger is the record everything else in the system agrees on. It is also the only place that
     * distinguishes a commit that happened from one the gate refused: both come back as an answer
     * to a call named {@code commit}, and only one of them left a transition behind.</p>
     *
     * <h2>Why every transition this reply wrote and not the last one</h2>
     *
     * <p>A reply may ask for more than one thing, and reaching the goal is a fact about the run
     * that nothing after it undoes. Read off the last transition alone, a reply that reached the
     * goal and then started a fresh episode would look like a run that had merely started one, and
     * would carry on past the thing it was asked for. An episode being over is the opposite kind of
     * fact -- it is true of now, and a reset in the same reply has genuinely ended it -- so that
     * one is still read off the last.</p>
     *
     * @param before how long the ledger was before this reply was answered
     */
    private RunStatus reached(int before) {
        int written = session.ledger().size() - before;
        if (written <= 0) {
            return RunStatus.RUNNING;
        }
        List<Transition> since = session.ledger().tail(written);
        for (Transition transition : since) {
            if (transition.reachedGoal()) {
                return RunStatus.GOAL;
            }
        }
        return since.get(since.size() - 1).endedEpisode() ? RunStatus.TERMINAL : RunStatus.RUNNING;
    }

    /** What is done between one round of thinking and the next. */
    private void afterDeliberation() {
        hearFromOutside();
        Budget budget = session.budget();
        budget.record(progress());
        String plateau = budget.plateau();
        if (plateau != null) {
            handOverOrSayStalled(plateau);
        }
    }

    /**
     * Puts in front of the agent what the world outside the run has to say before its next round.
     *
     * <p>Between rounds and nowhere else: a round ends at the first thing that happened to the
     * world, so this is the one moment at which the agent is about to look at where it stands with
     * nothing half-done behind it. Said as the driver, like everything else the driver says.</p>
     */
    private void hearFromOutside() {
        String said = signals.beforeRound();
        if (!said.isBlank()) {
            context.add(Turn.harness(SPEAKING + said));
        }
        for (String message : signals.fromThePerson()) {
            context.add(Turn.person(message));
        }
    }

    /**
     * Answers a plateau: a stronger reasoner takes over, or whoever is watching is told once.
     *
     * <p>Nobody stronger left is not an error and not a reason to stop -- exploration can
     * legitimately certify nothing for a while -- but the one thing a stalled run cannot do for
     * itself is acquire a stronger reasoner, so whoever is watching is told while there is still
     * budget left to spend on the answer.</p>
     */
    private void handOverOrSayStalled(String plateau) {
        if (reasonerAt + 1 < reasoners.size()) {
            escalate(plateau);
        } else if (!saidStalled) {
            saidStalled = true;
            watch.stalled(plateau);
        }
    }

    /**
     * Where the run stands, taken from the certificate that was filed rather than the one being
     * held.
     *
     * <p>A standing certificate stops covering the ledger the moment anything is committed, and is
     * answered for as absent from then on. Read from there, every deliberation that acted would
     * report nothing certified, and a run that was learning steadily would look like a plateau.</p>
     */
    private Progress progress() {
        Spend  spend  = session.budget().spend();
        String latest = session.registry().latest();
        Object filed  = latest == null ? null : session.registry().certificate(latest);
        return new Progress(spend.deliberations(), count(filed, "ok"), count(filed, "mismatched"),
                            session.ledger().size(), latest, spend.actions());
    }

    private static int count(Object certificate, String field) {
        Object value = certificate == null ? null : Json.at(certificate, field);
        return value instanceof Number number ? number.intValue() : 0;
    }

    /** Hands the session to the next reasoner up, and tells it what it has walked into. */
    private void escalate(String reason) {
        reasonerAt++;
        escalations++;
        watch.escalated(reasoner().name(), reason);
        context.add(Turn.harness(
                SPEAKING + "the run has stopped getting anywhere: " + reason
                + ". A stronger reasoner has taken this over. Read the beliefs and the latest "
                + "certificate before going on." + BREAK + toolbox.status() + BREAK
                + session.beliefs().render()));
    }

    /** Where the run stands, as a compacted transcript says it in place of what it gave up. */
    private String whereTheRunStands() {
        return toolbox.status() + BREAK + session.beliefs().render() + BREAK + "notes:"
               + System.lineSeparator() + session.notes().tail(NOTES_CARRIED);
    }

    private RunResult ended(RunStatus status, String text) {
        Spend     spend  = session.budget().spend();
        RunResult result = new RunResult(status, spend.deliberations(), spend.actions(),
                                         session.ledger().size(), escalations, text);
        watch.ended(result);
        return result;
    }

    private Reasoner reasoner() {
        return reasoners.get(reasonerAt);
    }

    private static String refusedToAct(int replies) {
        return SystemPrompt.STUCK + ": " + replies + " turns in a row ended without acting and "
               + "without saying what was blocking; the harness stopped the run.";
    }

    private static String readingRatherThanActing(int calls) {
        return SPEAKING + "you have made " + calls + " calls without acting. Commit an experiment "
               + "now -- a short blind probe, or a plan against a certified model -- or reply "
               + SystemPrompt.STUCK + " with the question that is blocking you.";
    }
}
