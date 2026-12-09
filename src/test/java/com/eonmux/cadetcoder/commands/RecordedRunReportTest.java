package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.harness.run.RecordedRun;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.harness.run.RunSummary;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One recorded agent run, printed in full.
 */
public class RecordedRunReportTest {

    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.restore();
    }

    private RunRecord record(String name) throws IOException {
        return new RunRecord(Files.createDirectories(project.getRoot().toPath()
                                                            .resolve(RunRecord.RUNS).resolve(name)));
    }

    private RunRecord finished(String name) throws IOException {
        RunRecord record = record(name);
        record.describe(new RunSummary("make the parser reject an empty block", "bash true",
                                       "2026-01-01T10:00:00Z", "2026-01-01T10:04:00Z", "DONE",
                                       7, 4, 9, 0, "DONE: the test passes"));
        return record;
    }

    @Test
    public void aWholeRecordIsPrintedWithWhereItLives() throws IOException {
        RunRecord record = finished("20260101-100000-a");

        boolean whole = RecordedRunReport.printInFull(RecordedRun.at(record.directory()));

        assertThat(whole).isTrue();
        assertThat(output.getAllOutput()).contains("Run 20260101-100000-a")
                                         .contains("make the parser reject an empty block")
                                         .contains("models: none were written")
                                         .contains("record: " + record.directory());
    }

    @Test
    public void aRecordWhoseSummaryCannotBeReadIsReportedAsNotWhole() throws IOException {
        RunRecord torn = record("20260101-110000-torn");
        Files.writeString(torn.summaryFile(), "not a summary");

        boolean whole = RecordedRunReport.printInFull(RecordedRun.at(torn.directory()));

        assertThat(whole).isFalse();
        assertThat(output.getAllOutput()).contains("record: " + torn.directory());
    }

    @Test
    public void longNotesAreCutAndTheReaderIsSentToTheFile() throws IOException {
        RunRecord record = finished("20260101-100000-a");
        int       lines  = RecordedRunReport.NOTES_LINES + 5;
        Files.writeString(record.notes(), IntStream.rangeClosed(1, lines)
                                                   .mapToObj(at -> "note " + at)
                                                   .collect(Collectors.joining("\n")));

        RecordedRunReport.printInFull(RecordedRun.at(record.directory()));

        assertThat(output.getAllOutput()).contains("note " + RecordedRunReport.NOTES_LINES)
                                         .doesNotContain("note " + lines)
                                         .contains("... 5 more lines in " + record.notes());
    }
}
