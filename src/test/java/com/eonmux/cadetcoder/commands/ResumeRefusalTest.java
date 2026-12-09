package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.session.ResumePoint;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Why a resume point cannot be carried on, decided before anything starts.
 */
public class ResumeRefusalTest {

    /** No workers are running, so only what the point itself says can refuse it. */
    private final WorkerRegistry workers = new WorkerRegistry();

    private static ResumePoint point(String kind, ResumePoint.Chat chat, ResumePoint.Loop loop) {
        return new ResumePoint(kind, "/project", 0L, ResumePoint.THIS_PROCESS, List.of(), chat,
                               null, loop, List.of(), List.of(), List.of());
    }

    @Test
    public void aPointThatDoesNotSayItsKindIsRefused() {
        assertThat(ResumeRefusal.of(point(null, null, null), workers))
                .contains("The saved point does not say what kind of run it was.");
    }

    @Test
    public void aChatWithABlankRequestIsRefused() {
        ResumePoint.Chat blank = new ResumePoint.Chat("   ", List.of(), 0);

        assertThat(ResumeRefusal.of(point(ResumePoint.CHAT, blank, null), workers))
                .contains("The interrupted chat has no request to carry on.");
    }

    @Test
    public void aChatWithARequestCanStart() {
        ResumePoint.Chat chat = new ResumePoint.Chat("fix the parser", List.of(), 0);

        assertThat(ResumeRefusal.of(point(ResumePoint.CHAT, chat, null), workers)).isEmpty();
    }

    @Test
    public void anAgentWithoutItsRecordIsRefused() {
        assertThat(ResumeRefusal.of(point(ResumePoint.AGENT, null, null), workers))
                .contains("The interrupted agent has no task to carry on.");
    }

    @Test
    public void aLoopThatHoldsNoPassIsRefusedAndSaysWhy() {
        assertThat(ResumeRefusal.of(point(ResumePoint.LOOPFRESH, null, null), workers))
                .contains("The interrupted loop cannot be read back: it holds no pass");
    }

    @Test
    public void aKindThisVersionDoesNotKnowIsRefusedByName() {
        assertThat(ResumeRefusal.of(point("future", null, null), workers))
                .contains("This CadetCoder cannot resume a run of kind 'future'.");
    }
}
