package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How a saved resume point reads to the person deciding whether to carry it on.
 */
public class ResumePointReportTest {

    /** A zone that is not UTC, so a time written in any other zone is told apart. */
    private static final Clock TOKYO = Clock.fixed(Instant.EPOCH, ZoneId.of("Asia/Tokyo"));

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.restore();
    }

    private static ResumePoint point(String kind, ResumePoint.Chat chat, List<ResumePoint.Worker> workers) {
        return new ResumePoint(kind, "/project", 0L, ResumePoint.THIS_PROCESS, List.of(), chat,
                               null, null, workers, List.of(), List.of());
    }

    @Test
    public void aPointThatDoesNotSayItsKindIsARun() {
        assertThat(ResumePointReport.about(point(null, null, List.of()))).isEqualTo("run");
    }

    @Test
    public void aChatPointWithoutItsChatIsNamedByItsKindAlone() {
        assertThat(ResumePointReport.about(point(ResumePoint.CHAT, null, List.of()))).isEqualTo("chat run");
    }

    @Test
    public void aChatIsNamedByTheFirstLineOfItsRequest() {
        ResumePoint.Chat chat = new ResumePoint.Chat("  fix the parser\nand its tests", List.of(), 0);

        assertThat(ResumePointReport.about(point(ResumePoint.CHAT, chat, List.of())))
                .isEqualTo("chat: fix the parser");
    }

    @Test
    public void aWorkersRunIsNamedByHowManyOfItsWorkersFinished() {
        List<ResumePoint.Worker> workers = List.of(
                new ResumePoint.Worker(1, "a", "COMPLETED", List.of()),
                new ResumePoint.Worker(2, "b", ResumePoint.UNFINISHED, List.of()));

        assertThat(ResumePointReport.about(point(ResumePoint.WORKERS, null, workers)))
                .isEqualTo("workers run: 1 of 2 finished");
    }

    @Test
    public void aKindThisVersionDoesNotKnowIsNamedByItsKind() {
        assertThat(ResumePointReport.about(point("future", null, List.of()))).isEqualTo("future run");
    }

    @Test
    public void aLongFirstLineIsCutToFitAHeading() {
        String cut = ResumePointReport.firstLine("x".repeat(100));

        assertThat(cut).isEqualTo("x".repeat(80) + "...");
        assertThat(ResumePointReport.firstLine(null)).isEmpty();
    }

    @Test
    public void showingAPointListsItsWorkersAndHowToCarryItOn() {
        List<ResumePoint.Worker> workers = List.of(
                new ResumePoint.Worker(1, "review retries", "COMPLETED", List.of()),
                new ResumePoint.Worker(2, "review the UI", ResumePoint.UNFINISHED, List.of()));

        ResumePointReport.show(point(ResumePoint.WORKERS, null, workers), TOKYO);

        assertThat(output.getAllOutput()).contains("The interrupted workers run: 1 of 2 finished")
                                         .contains("in /project.")
                                         .contains("completed")
                                         .contains("unfinished")
                                         .contains("review the UI")
                                         .contains("resume discard");
    }

    @Test
    public void theMomentARunWasInterruptedIsWrittenInTheClocksZone() {
        assertThat(ResumePointReport.when(point(ResumePoint.CHAT, null, List.of()), TOKYO))
                .as("interrupted at the epoch, which is nine in the morning in Tokyo")
                .isEqualTo("1970-01-01 09:00");
    }
}
