package com.eonmux.cadetcoder.util;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;

/** A failure is told to the person by its reason, never by its Java class name. */
class FailureReasonTest {

    @Test
    void aFailureIsToldByItsMessage() {
        assertThat(FailureReason.of(new IllegalStateException("  the index is closed  ")))
                .isEqualTo("the index is closed");
    }

    @Test
    void aFailureWithoutAMessageIsAnInternalErrorAndNotItsType() {
        assertThat(FailureReason.of(new IllegalStateException()))
                .isEqualTo(FailureReason.INTERNAL_ERROR)
                .doesNotContain("IllegalStateException");
        assertThat(FailureReason.of(new IllegalArgumentException(" ")))
                .isEqualTo(FailureReason.INTERNAL_ERROR);
        assertThat(FailureReason.of(null)).isEqualTo(FailureReason.INTERNAL_ERROR);
    }

    @Test
    void theInternalErrorSaysWhereItsDetailsAre() {
        assertThat(FailureReason.INTERNAL_ERROR).contains("internal error").contains("debug log");
    }

    @Test
    void aWrapperMadeFromItsCauseIsToldByTheCausesReason() {
        IOException cause = new IOException("the disk is full");

        assertThat(FailureReason.of(new RuntimeException(cause))).isEqualTo("the disk is full");
        assertThat(FailureReason.of(new CompletionException(cause))).isEqualTo("the disk is full");
        assertThat(FailureReason.of(new ExecutionException(cause))).isEqualTo("the disk is full");
        assertThat(FailureReason.of(new RuntimeException(null, cause))).isEqualTo("the disk is full");
    }

    /** What {@code Files.lines} and {@code Files.walk} throw when a file cannot be decoded. */
    @Test
    void anUncheckedIoFailureIsToldByTheFailureItCarries() {
        UncheckedIOException wrapped = new UncheckedIOException(new MalformedInputException(1));

        assertThat(FailureReason.of(wrapped))
                .isEqualTo("Input length = 1")
                .doesNotContain("java.");
    }

    @Test
    void wrappersAreFollowedDownToTheFirstReasonOfTheirOwn() {
        Throwable layered = new CompletionException(new RuntimeException(
                new UncheckedIOException("reading notes.txt failed", new IOException("gone"))));

        assertThat(FailureReason.of(layered)).isEqualTo("reading notes.txt failed");
    }

    @Test
    void aWrapperThatSaysSomethingOfItsOwnIsToldByThat() {
        assertThat(FailureReason.of(new IllegalStateException("could not save the session",
                                                              new IOException("gone"))))
                .isEqualTo("could not save the session");
    }

    @Test
    void aWrapperAroundADefectIsAnInternalError() {
        assertThat(FailureReason.of(new RuntimeException(new ArithmeticException("/ by zero"))))
                .isEqualTo(FailureReason.INTERNAL_ERROR);
    }

    /** The JVM's own message names the method and the variable: written for a programmer. */
    @Test
    void aNullPointerTheJvmRaisedIsAnInternalError() {
        Map<String, List<String>> nothing = Map.of();
        NullPointerException raised = null;
        try {
            nothing.get("absent").size();
        } catch (NullPointerException e) {
            raised = e;
        }

        assertThat(raised).isNotNull();
        assertThat(FailureReason.of(raised))
                .isEqualTo(FailureReason.INTERNAL_ERROR)
                .doesNotContain("java.util.List");
    }

    @Test
    void everyDefectIsAnInternalErrorWhateverItsMessageSays() {
        for (Throwable defect : List.of(
                new ClassCastException("class java.lang.String cannot be cast to class java.util.Map"),
                new IndexOutOfBoundsException("Index 3 out of bounds for length 2"),
                new ArrayIndexOutOfBoundsException("Index 3 out of bounds for length 2"),
                new ArithmeticException("/ by zero"),
                new AssertionError("unreachable"),
                new NoClassDefFoundError("com/eonmux/cadetcoder/Missing"))) {
            assertThat(FailureReason.of(defect)).as(defect.toString())
                                                .isEqualTo(FailureReason.INTERNAL_ERROR);
        }
    }

    @Test
    void aMachineOutOfAResourceKeepsItsReason() {
        assertThat(FailureReason.of(new OutOfMemoryError("unable to create native thread")))
                .isEqualTo("unable to create native thread");
    }

    @Test
    void aBarePathIsToldWhatIsWrongWithIt() {
        assertThat(FailureReason.of(new NoSuchFileException("/p/notes.txt")))
                .isEqualTo("/p/notes.txt does not exist");
        assertThat(FailureReason.of(new AccessDeniedException("/p/notes.txt")))
                .isEqualTo("permission to /p/notes.txt was denied");
        assertThat(FailureReason.of(new FileSystemException("/p/write.lock")))
                .isEqualTo("the file system refused /p/write.lock");
        assertThat(FailureReason.of(new FileSystemException("/p/a", null, "Read-only file system")))
                .isEqualTo("/p/a: Read-only file system");
    }
}
