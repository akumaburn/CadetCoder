package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.ui.TuiMode;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In the shell, the lines of a file that {@code read}, {@code multiread} and {@code grep} show are
 * marked as program output.
 *
 * <p>The shell renders a result as Markdown. A file's lines are not Markdown: read as Markdown,
 * {@code **}{@code /*.java} in a glob became bold text and {@code __init__} lost its underscores.
 * See {@link ProgramOutput}.</p>
 */
public class AfilesLinesAreShownAsTheyAreWrittenTest {

    private static final String LINE = "**/*.java and __init__";

    @Rule
    public TemporaryFolder folder = new ProjectFolder();

    private TestOutputCapture output;
    private String            previousTuiMode;

    @Before
    public void setUp() {
        previousTuiMode = System.getProperty(TuiMode.OVERRIDE_PROPERTY);
        System.setProperty(TuiMode.OVERRIDE_PROPERTY, "true");
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        if (previousTuiMode == null) {
            System.clearProperty(TuiMode.OVERRIDE_PROPERTY);
        } else {
            System.setProperty(TuiMode.OVERRIDE_PROPERTY, previousTuiMode);
        }
    }

    @Test
    public void readMarksTheLinesOfAFile() throws Exception {
        Path file = write("glob.txt");

        assertThat(TestServices.create().command(ReadCommand.class).execute(new String[] {file.toString()})).isZero();

        assertMarkedAround(LINE);
    }

    @Test
    public void multireadMarksTheLinesOfEachFile() throws Exception {
        Path file = write("glob.txt");

        assertThat(TestServices.create().command(MultiReadCommand.class).execute(new String[] {file.toString()})).isZero();

        assertMarkedAround(LINE);
    }

    @Test
    public void grepMarksTheMatchingLines() throws Exception {
        write("glob.txt");
        TestServices services = TestServices.create();
        services.settings().getUi().setColorEnabled(false);

        assertThat(services.command(GrepCommand.class).execute(
                new String[] {"__init__", "-p", folder.getRoot().getAbsolutePath()})).isZero();

        assertMarkedAround(LINE);
    }

    private Path write(String name) throws Exception {
        Path file = folder.getRoot().toPath().resolve(name);
        Files.writeString(file, "first\n" + LINE + "\nlast\n");
        return file;
    }

    private void assertMarkedAround(String text) {
        String printed = output.getAllOutput();
        int    at      = printed.indexOf(text);
        assertThat(at).isNotNegative();
        assertThat(printed.lastIndexOf(ProgramOutput.OPEN, at)).isNotNegative();
        assertThat(printed.lastIndexOf(ProgramOutput.OPEN, at))
                .isGreaterThan(printed.lastIndexOf(ProgramOutput.CLOSE, at));
        assertThat(printed.indexOf(ProgramOutput.CLOSE, at)).isGreaterThan(at);
    }
}
