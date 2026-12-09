package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerResult;
import com.eonmux.cadetcoder.agents.WorkerTask;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the results of a workers run are printed and what exit code the run answers with.
 */
public class WorkerResultReportTest {

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.restore();
    }

    private static WorkerResult result(int index, WorkerResult.Status status, String failure) {
        return new WorkerResult(new WorkerTask(index, "task " + index, ""), status,
                                List.of("line of worker " + index), 1500, failure);
    }

    @Test
    public void aRunInWhichEveryStartedWorkerSucceededExitsZero() {
        List<WorkerResult> results = List.of(result(1, WorkerResult.Status.COMPLETED, null),
                                             result(2, WorkerResult.Status.COMPLETED, null));

        assertThat(WorkerResultReport.printSummary(results, 2, 3000)).isZero();
        assertThat(output.getAllOutput()).contains("2 of 2 succeeded in");
    }

    @Test
    public void aRunThatLostWorkersIsMeasuredAgainstWhatItStarted() {
        List<WorkerResult> results = List.of(result(1, WorkerResult.Status.COMPLETED, null));

        assertThat(WorkerResultReport.printSummary(results, 2, 3000)).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("1 of 2 succeeded in");
    }

    @Test
    public void eachEndingHasItsOwnMark() {
        assertThat(WorkerResultReport.mark(result(1, WorkerResult.Status.COMPLETED, null))).isEqualTo("ok  ");
        assertThat(WorkerResultReport.mark(result(1, WorkerResult.Status.INTERRUPTED, null))).isEqualTo("stop");
        assertThat(WorkerResultReport.mark(result(1, WorkerResult.Status.FAILED, null))).isEqualTo("fail");
    }

    @Test
    public void aFailedWorkerIsPrintedWithItsOutputAndWhyItFailed() {
        WorkerResultReport.printWorker(result(3, WorkerResult.Status.FAILED, "no provider"));

        assertThat(output.getAllOutput()).contains("line of worker 3")
                                         .contains("failed after")
                                         .contains("no provider");
    }

    @Test
    public void aResumptionNamesTheKeptAndTheRunAgainWorkers() {
        ResumedWorkers resumed = ResumedWorkers.from(
                List.of(new ResumePoint.Worker(1, "kept task", "COMPLETED", List.of("kept output")),
                        new ResumePoint.Worker(2, "again task", ResumePoint.UNFINISHED, List.of())),
                "", "");

        WorkerResultReport.printResumption(resumed, 2);

        assertThat(output.getAllOutput()).contains("Resuming 1 of 2 workers")
                                         .contains("kept     ")
                                         .contains("again    ")
                                         .contains("kept output");
    }
}
