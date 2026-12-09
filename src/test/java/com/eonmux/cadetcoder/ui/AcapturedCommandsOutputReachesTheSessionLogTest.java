package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.testing.Await;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The session log records what a command printed, on the plain command line as well as in the shell.
 *
 * <p><b>The defect</b>: {@link UnifiedOutput} states the invariant it works to -- a line is caught
 * in exactly one place and recorded there, by the router while the shell is drawing the screen and
 * by these methods when it is not. The second half was not true. Outside the shell, a line taken by
 * the calling thread's collector was answered with {@code true} and went no further, so it reached
 * the model and the caller and never reached {@link SessionLogger#logCommandOutput}. Every command
 * a non-TUI run captured -- which is all of them -- was recorded as having started and ended with
 * nothing in between, and the file that exists to say what happened said the least about the runs
 * least able to show it any other way.</p>
 *
 * <p>{@code OutputCapture}'s stream bridge already does this for a raw {@code System.out} write a
 * collector takes. The two halves have to agree, or a line is either lost or recorded twice.</p>
 */
public class AcapturedCommandsOutputReachesTheSessionLogTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** Distinct per test, so a line is known to be this test's own. */
    private final String marker = "captured-" + UUID.randomUUID();

    /** A session log of this test's own, started over the shipped settings in a sandbox. */
    @Before
    public void startASessionLogOfOurOwn() throws Exception {
        forgetTheSessionLogger();
        TestServices.create(folder.getRoot().toPath());
        assertThat(SessionLogger.getInstance().getSessionLogFile())
                .as("session logging is on by default; with no log file this test proves nothing")
                .isNotNull();
    }

    @After
    public void stopIt() throws Exception {
        try {
            SessionLogger mine = currentLogger();
            if (mine != null) {
                mine.shutdown();
            }
        } finally {
            forgetTheSessionLogger();
        }
    }

    private static SessionLogger currentLogger() throws Exception {
        Field instance = SessionLogger.class.getDeclaredField("instance");
        instance.setAccessible(true);
        return (SessionLogger) instance.get(null);
    }

    private static void forgetTheSessionLogger() throws Exception {
        Field logger = SessionLogger.class.getDeclaredField("instance");
        logger.setAccessible(true);
        logger.set(null, null);
    }

    private static String sessionLog() {
        Path file = SessionLogger.getInstance().getSessionLogFile();
        try {
            return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        } catch (IOException halfWritten) {
            return "";
        }
    }

    private static void awaitLogged(String text) {
        Await.until("the session log to carry " + text, () -> sessionLog().contains(text));
    }

    @Test
    public void alineTakenByAcollectorIsStillWrittenToTheSessionLog() {
        assertThat(OutputRouter.getInstance().isRouting())
                .as("this case is about the path taken when the shell is NOT drawing the screen")
                .isFalse();

        OutputCapture.collect(() -> UnifiedOutput.println("a captured line " + marker));

        awaitLogged("a captured line " + marker);
        assertThat(sessionLog()).contains("a captured line " + marker);
    }

    /** Errors, fragments and formatted output go through the same door and are recorded too. */
    @Test
    public void everyWayOfPrintingIsRecordedRatherThanOnlyPrintln() {
        OutputCapture.collect(() -> {
            UnifiedOutput.printlnErr("could not read pom.xml " + marker);
            UnifiedOutput.printf("%d of %d %s%n", 2, 5, marker);
        });

        awaitLogged("2 of 5 " + marker);
        assertThat(sessionLog()).contains("could not read pom.xml " + marker)
                                .contains("2 of 5 " + marker);
    }

    /**
     * Nothing is recorded twice. A line nobody is collecting goes to the console, and the console is
     * where the router records it when there is one; recording it here as well would put every line
     * of an uncaptured run in the log twice.
     */
    @Test
    public void alineNobodyIsCollectingIsLeftToWhoeverPrintsIt() {
        UnifiedOutput.println("an uncollected line " + marker);
        // One writer takes the entries in the order they were logged, so once this one is in the
        // file the line above would be too, had it been recorded.
        SessionLogger.getInstance().logSessionEvent("after the line", marker);

        awaitLogged("after the line: " + marker);
        assertThat(sessionLog()).doesNotContain("an uncollected line " + marker);
    }
}
