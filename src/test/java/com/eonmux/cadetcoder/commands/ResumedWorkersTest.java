package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerResult;
import com.eonmux.cadetcoder.resume.ResumeBriefing;
import com.eonmux.cadetcoder.session.ResumePoint;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How an interrupted workers run is split into the results it keeps and the tasks it runs again.
 */
public class ResumedWorkersTest {

    private static final ResumePoint.Worker DONE =
            new ResumePoint.Worker(1, "review retries", "COMPLETED", List.of("all good"));
    private static final ResumePoint.Worker STOPPED =
            new ResumePoint.Worker(2, "review the UI", ResumePoint.UNFINISHED, List.of("halfway"));

    @Test
    public void aWorkerThatFinishedKeepsItsResult() {
        ResumedWorkers resumed = ResumedWorkers.from(List.of(DONE, STOPPED), "shared", "");

        assertThat(resumed.kept()).hasSize(1);
        WorkerResult kept = resumed.kept().get(0);
        assertThat(kept.task().index()).isEqualTo(1);
        assertThat(kept.status()).isEqualTo(WorkerResult.Status.COMPLETED);
        assertThat(kept.output()).containsExactly("all good");
    }

    @Test
    public void aWorkerThatWasStoppedRunsItsTaskAgainUnderItsOwnNumber() {
        ResumedWorkers resumed = ResumedWorkers.from(List.of(DONE, STOPPED), "shared", "");

        assertThat(resumed.tasks()).hasSize(1);
        assertThat(resumed.tasks().get(0).index()).isEqualTo(2);
        assertThat(resumed.tasks().get(0).task()).isEqualTo("review the UI");
    }

    @Test
    public void aTaskRunAgainIsToldOfTheInterruptAndWhatItPrintedBefore() {
        String briefing = ResumedWorkers.againBriefing("shared", STOPPED, "  look at the diff  ");

        assertThat(briefing).startsWith("shared\n\nThe user interrupted an earlier run of this task")
                            .contains("\nlook at the diff\n")
                            .contains("What the earlier worker printed before it was stopped:\nhalfway")
                            .endsWith(ResumeBriefing.STOPPED_IS_NOT_REFUSED + "\n" + ResumeBriefing.CARRY_ON);
    }

    @Test
    public void withNoSharedBriefingTheInterruptOpensTheBriefing() {
        ResumePoint.Worker silent = new ResumePoint.Worker(3, "index", ResumePoint.UNFINISHED, List.of());

        String briefing = ResumedWorkers.againBriefing("", silent, null);

        assertThat(briefing).startsWith("The user interrupted an earlier run of this task")
                            .doesNotContain("What the earlier worker printed");
    }
}
