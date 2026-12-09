package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.ThemedLogConsole;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** How a verbose trace line is shaped and where it is printed, on the program's own console. */
public class VerboseTraceTest {

    private PrintStream           originalOut;
    private PrintStream           originalErr;
    private ByteArrayOutputStream out;
    private ByteArrayOutputStream err;

    @Before
    public void captureConsole() {
        originalOut = System.out;
        originalErr = System.err;
        out = new ByteArrayOutputStream();
        err = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
        LoggingConfiguration.bindConsole(new ThemedLogConsole());
    }

    @After
    public void restoreConsole() {
        System.setOut(originalOut);
        System.setErr(originalErr);
        LoggingConfiguration.reset();
    }

    @Test
    public void anUnmarkedLineIsIndentedLikeADetail() {
        VerboseTrace.line("step", LogConsole.Mark.NONE);

        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("  step" + System.lineSeparator());
    }

    @Test
    public void aWarningCarriesTheSharedWarningMarker() {
        VerboseTrace.line("slow", LogConsole.Mark.WARNING);

        assertThat(out.toString(StandardCharsets.UTF_8))
                .isEqualTo(Glyphs.system().warningMarker() + " slow" + System.lineSeparator());
    }

    @Test
    public void anErrorLineGoesToStandardError() {
        VerboseTrace.line("broke", LogConsole.Mark.ERROR);

        assertThat(err.toString(StandardCharsets.UTF_8))
                .isEqualTo(Glyphs.system().errorMarker() + " broke" + System.lineSeparator());
        assertThat(out.toString(StandardCharsets.UTF_8)).isEmpty();
    }

    @Test
    public void anAbsentDetailPrintsNothing() {
        VerboseTrace.detailIfAny(null);
        VerboseTrace.detailIfAny("");

        assertThat(out.toString(StandardCharsets.UTF_8)).isEmpty();
    }

    @Test
    public void aStampedLineStartsWithTheTimeOfDay() {
        assertThat(VerboseTrace.stamped("text")).matches("\\[\\d{2}:\\d{2}:\\d{2}\\.\\d{3}] text");
    }

    @Test
    public void longTextIsCutToItsLimitWithAnEllipsis() {
        assertThat(VerboseTrace.truncated("abcdefghij", 8)).isEqualTo("abcde...");
        assertThat(VerboseTrace.truncated("abc", 8)).isEqualTo("abc");
        assertThat(VerboseTrace.truncated(null, 8)).isEqualTo("null");
    }

    @Test
    public void aPathUnderTheHomeDirectoryIsShownFromTilde() {
        String home = System.getProperty("user.home");

        assertThat(VerboseTrace.shortPath(home + "/a.txt")).isEqualTo("~/a.txt");
    }

    @Test
    public void aLongPathIsShownAsItsLastTwoComponents() {
        String path = "/outside/the/home/directory/with/a/great/many/levels/to/it/file.txt";

        assertThat(VerboseTrace.shortPath(path)).isEqualTo(".../it/file.txt");
    }
}
