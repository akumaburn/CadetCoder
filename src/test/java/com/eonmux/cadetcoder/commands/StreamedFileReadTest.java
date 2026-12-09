package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** A range of a file shown line by line, as {@code read} shows a large one. */
class StreamedFileReadTest {

    @TempDir
    Path folder;

    private final LoggingCommandSupport log = new LoggingCommandSupport() { };

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    private Path fileOf(int lines) throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= lines; i++) {
            text.append("line ").append(i).append('\n');
        }
        return Files.writeString(folder.resolve("subject.txt"), text.toString());
    }

    @Test
    void theRangeIsShownWithItsNumbersAndTheLengthOfTheFile() throws Exception {
        Path file = fileOf(5);

        int exitCode = new StreamedFileRead(log, null, file).show(2, 3);

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput())
                .contains(ReadCommand.numberedLine(2, "line 2").trim())
                .contains(ReadCommand.numberedLine(3, "line 3").trim())
                .doesNotContain("line 4")
                .contains("Showing lines 2-3 of 5");
    }

    @Test
    void aRangeToTheEndSaysNothingWasLeftOut() throws Exception {
        Path file = fileOf(3);

        int exitCode = new StreamedFileRead(log, null, file).show(1, 10);

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput()).contains("line 3").doesNotContain("Showing lines");
    }

    @Test
    void aStartPastTheEndIsNotAsuccess() throws Exception {
        Path file = fileOf(3);

        int exitCode = new StreamedFileRead(log, null, file).show(4, 10);

        assertThat(exitCode).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Requested offset 4 is beyond end of file (3 lines)");
    }

    @Test
    void anEmptyFileIsSaidToBeEmpty() throws Exception {
        Path file = Files.writeString(folder.resolve("empty.txt"), "");

        int exitCode = new StreamedFileRead(log, null, file).show(1, 10);

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput()).contains("File is empty");
    }

    @Test
    void aStopAskedForWhileCountingEndsTheReadBeforeAnythingIsShown() throws Exception {
        Path file = fileOf(2500);
        CommandRegistry.InterruptionContext stopped = new CommandRegistry.InterruptionContext();
        stopped.setInterrupted(true);

        int exitCode = new StreamedFileRead(log, stopped, file).show(1, 10);

        assertThat(exitCode).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Operation interrupted by user")
                                         .doesNotContain("line 1\n");
    }

    @Test
    void aVeryLongLineIsCutShort() throws Exception {
        Path file = Files.writeString(folder.resolve("wide.txt"), "y".repeat(250) + "\n");

        new StreamedFileRead(log, null, file).show(1, 1);

        assertThat(output.getAllOutput()).contains("y".repeat(200) + "... (truncated)")
                                         .doesNotContain("y".repeat(201));
    }
}
