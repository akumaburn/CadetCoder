package com.eonmux.cadetcoder.error;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.*;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;

import static com.eonmux.cadetcoder.testsupport.ConsoleAssertions.assertError;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a user is told when an exception escapes a command's own error handling.
 */
public class FailureReporterTest {

    private TestOutputCapture outputCapture;
    private TestServices      services;
    private FailureReporter   failureReporter;

    @Before
    public void setUp() {
        services        = TestServices.create();
        outputCapture   = new TestOutputCapture();
        failureReporter = services.services().failures();
    }

    @After
    public void tearDown() {
        outputCapture.restore();
    }

    @Test
    public void theMessageIsReportedOnce() {
        failureReporter.handleException(new Exception("Generic error"));

        String output = outputCapture.getAllOutput();
        assertError(output, "Generic error");
        assertThat(countOccurrences(output, "Generic error"))
                .as("one failure, one line about it")
                .isEqualTo(1);
    }

    @Test
    public void nothingIsSaidAboutRecoveriesThatCannotHelp() {
        failureReporter.handleException(new IOException("Test IO error"));

        String output = outputCapture.getAllOutput();
        assertError(output, "Test IO error");
        assertThat(output)
                .doesNotContain("Attempting to reload configuration")
                .doesNotContain("Configuration reloaded")
                .doesNotContain("Unhandled exception type");
    }

    @Test
    public void anIllegalStateIsNotAnsweredByResettingTheAiClient() {
        failureReporter.handleException(new IllegalStateException("ContextEngine has been closed"));

        String output = outputCapture.getAllOutput();
        assertError(output, "ContextEngine has been closed");
        assertThat(output)
                .doesNotContain("Attempting to reset AI client")
                .doesNotContain("AI client reset");
    }

    /**
     * The reason the {@code IOException} recovery had to go: it re-read the configuration from
     * disk, and the flags the user passed on the command line live only in memory.
     */
    @Test
    public void runtimeConfigurationSurvivesAnException() {
        services.settings().getSecurity().setReadOnlyMode(true);

        failureReporter.handleException(new IOException("unrelated failure while reading a file"));

        assertThat(services.settings().getSecurity().isReadOnlyMode())
                .as("--read-only must not be revoked by an unrelated error")
                .isTrue();
    }

    @Test
    public void aMessagelessExceptionIsAnInternalErrorAndNotItsType() {
        failureReporter.handleException(new NullPointerException());

        String output = outputCapture.getAllOutput();
        assertError(output, "The command failed: an internal error");
        assertThat(output).doesNotContain("NullPointerException");
    }

    /**
     * Lucene and the java.nio file-system exceptions report a path and nothing else, so the line
     * says what is wrong with the path, in words rather than the exception's type.
     */
    @Test
    public void aBarePathIsToldWhatIsWrongWithIt() {
        assertThat(FailureReporter.describe(new FileSystemException("/project/.cadet/index/write.lock")))
                .isEqualTo("The command failed: the file system refused /project/.cadet/index/write.lock.");
        assertThat(FailureReporter.describe(new NoSuchFileException("/project/notes.txt")))
                .isEqualTo("The command failed: /project/notes.txt does not exist.");
    }

    @Test
    public void aBareTokenThatIsNoPathIsStillSaidToBeAFailure() {
        assertThat(FailureReporter.describe(new IllegalArgumentException("lucene95")))
                .isEqualTo("The command failed: lucene95.");
    }

    @Test
    public void aWrapperIsToldByTheReasonItWraps() {
        Exception wrapper = new RuntimeException(new IOException("the disk is full"));

        assertThat(FailureReporter.describe(wrapper)).isEqualTo("The command failed: the disk is full.");
    }

    @Test
    public void aDefectIsAnInternalErrorWhateverItsMessageSays() {
        Exception defect = new ClassCastException(
                "class java.lang.String cannot be cast to class java.util.Map");

        assertThat(FailureReporter.describe(defect))
                .startsWith("The command failed: an internal error")
                .doesNotContain("java.");
    }

    @Test
    public void anOrdinarySentenceIsLeftAlone() {
        assertThat(FailureReporter.describe(new IOException("Failed to push: remote rejected")))
                .isEqualTo("Failed to push: remote rejected");
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int at    = haystack.indexOf(needle);
        while (at >= 0) {
            count++;
            at = haystack.indexOf(needle, at + needle.length());
        }
        return count;
    }
}
