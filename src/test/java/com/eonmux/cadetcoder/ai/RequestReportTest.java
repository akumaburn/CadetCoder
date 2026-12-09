package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.RequestMetrics;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What a request that needed more than one attempt says about the attempts that did not answer.
 */
public class RequestReportTest {

    private TestOutputCapture output;

    @Before
    public void capture() {
        System.clearProperty("cadet.metrics.show");
        output = new TestOutputCapture();
    }

    @After
    public void release() {
        output.restore();
        System.clearProperty("cadet.metrics.show");
    }

    @Test
    public void aRequestAnsweredFirstTimeSaysNothingAboutRetries() {
        RequestReport.printRetryCost(1, 0);

        assertThat(output.getAllOutput()).doesNotContain("Answered on attempt");
    }

    @Test
    public void oneEarlierAttemptIsCountedInTheSingular() {
        RequestReport.printRetryCost(2, 1_500);

        assertThat(output.getAllOutput()).contains(
                "Answered on attempt 2; the 1 attempt before it and "
                + RequestMetrics.formatDuration(1_500) + " of waiting are not in the time above.");
    }

    @Test
    public void severalEarlierAttemptsAreCountedInThePlural() {
        RequestReport.printRetryCost(3, 0);

        assertThat(output.getAllOutput()).contains("the 2 attempts before it");
    }

    @Test
    public void aRunThatAskedForNoMetricsGetsNoRetryNote() {
        System.setProperty("cadet.metrics.show", "false");

        RequestReport.printRetryCost(2, 1_000);

        assertThat(output.getAllOutput()).doesNotContain("Answered on attempt");
    }

    /**
     * The report is printed from inside an attempt that has already answered: a line that cannot be
     * written must not leave it, or the answered request would be taken for a failed attempt.
     */
    @Test
    public void aMetricsLineThatCannotBeWrittenIsLeftOutRatherThanFailingTheRequest() {
        RequestMetrics metrics = mock(RequestMetrics.class);
        when(metrics.toSummaryLine(anyDouble(), anyLong()))
                .thenThrow(new IllegalArgumentException("no such format"));

        assertThatCode(() -> RequestReport.printMetrics(metrics, mock(RequestMetricsRecorder.class)))
                .doesNotThrowAnyException();
        assertThat(output.getAllOutput()).doesNotContain("no such format");
    }
}
