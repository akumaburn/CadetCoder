package com.eonmux.cadetcoder.harness.loop;

import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The transcript a run keeps, and what it answers to outside itself.
 *
 * <p>A run's transcript grows with every answer, and the model reading it has a window. What was
 * sent is measured, so the transcript can be cut back before the next request rather than after a
 * refusal; and a refusal that leaves nothing to cut is the provider's own, passed on as it was.</p>
 */
public class WhatARunSaysIsKeptInsideTheWindowTest {

    private static final String SYSTEM = "the standing instructions";

    private static WindowedTranscript window(HarnessLimits limits) {
        return new WindowedTranscript(SYSTEM, limits, RunWatch.silent(), () -> "where the run stands");
    }

    @Test
    public void whatIsSaidIsKeptInOrder() {
        WindowedTranscript context = window(HarnessLimits.standard());

        context.add(Turn.harness("begin"));
        context.add(Turn.agent("looking"));

        assertThat(context.transcript().turns()).containsExactly(Turn.harness("begin"),
                                                                 Turn.agent("looking"));
    }

    @Test
    public void aReasonerIsShownTheInstructionsAndEverythingSaidSoFar() {
        WindowedTranscript    context  = window(HarnessLimits.standard());
        ScriptedReasoner reasoner = ScriptedReasoner.saying("an answer");
        context.add(Turn.harness("begin"));

        Reply reply = context.ask(reasoner);

        assertThat(reply.text()).isEqualTo("an answer");
        assertThat(reasoner.systems()).containsExactly(SYSTEM);
        assertThat(reasoner.seen()).containsExactly(context.transcript());
    }

    @Test
    public void aRefusalThatLeavesNothingToGiveUpIsTheProvidersOwn() {
        WindowedTranscript         context  = window(HarnessLimits.standard());
        IllegalStateException provider = new IllegalStateException("prompt is too long");
        context.ask(ScriptedReasoner.saying("measured"));

        assertThatThrownBy(() -> context.refused(new PromptTooLong(provider, 0)))
                .isSameAs(provider);
    }

    @Test
    public void nothingIsCompactedBeforeAnythingHasBeenMeasured() {
        WindowedTranscript context = window(HarnessLimits.standard().withCompactionTokens(1));
        context.add(Turn.answer("x".repeat(1_000)));

        context.fitBeforeAsking();

        assertThat(context.transcript().squashed()).isZero();
    }

    @Test
    public void aRequestThatWouldNotFitHasItsOlderAnswersGivenUpFirst() {
        WindowedTranscript context = window(HarnessLimits.standard().withCompactionTokens(500)
                                                    .withKeepRecentAnswers(1));
        for (int i = 0; i < 4; i++) {
            context.add(Turn.answer(i + " " + "x".repeat(1_000)));
        }
        context.ask(ScriptedReasoner.saying("measured"));
        context.measured(new Reply("measured", 1, 1, 4_000));

        context.fitBeforeAsking();

        List<Turn> turns = context.transcript().turns();
        assertThat(context.transcript().squashed()).isPositive();
        assertThat(turns.get(turns.size() - 1).text())
                .startsWith(WindowedTranscript.SPEAKING + "the transcript was compacted")
                .endsWith("where the run stands");
    }

    @Test
    public void aRunIsWatchedByDefaultWithNobodyToCallItOffOrSpeakIntoIt() {
        RunWatch watch = RunWatch.silent();

        Oversight oversight = Oversight.watchedBy(watch);

        assertThat(oversight.watch()).isSameAs(watch);
        assertThat(oversight.stop().called()).isFalse();
        assertThat(oversight.signals().beforeRound()).isEmpty();
    }

    @Test
    public void aWayToCallARunOffAndSomethingToHearCanEachBeAdded() {
        RunStop    stop    = () -> true;
        RunSignals signals = RunSignals.none();

        Oversight oversight = Oversight.watchedBy(RunWatch.silent()).stoppedWhen(stop)
                                       .hearing(signals);

        assertThat(oversight.stop()).isSameAs(stop);
        assertThat(oversight.signals()).isSameAs(signals);
    }

    @Test
    public void aRunCannotAnswerToNobody() {
        assertThatThrownBy(() -> new Oversight(null, RunStop.never(), RunSignals.none()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("a run needs a watch, a way to be called off and somewhere to take "
                            + "signals from");
    }
}
