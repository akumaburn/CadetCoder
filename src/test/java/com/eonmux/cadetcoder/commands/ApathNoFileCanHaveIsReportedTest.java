package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A path no file system can hold, such as one with a NUL character in it, is reported by the
 * command that was given it rather than escaping it as an exception.
 */
public class ApathNoFileCanHaveIsReportedTest {

    private static final String IMPOSSIBLE = "bad\0name.txt";

    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    private TestOutputCapture           output;
    private String                      wasWorkingDir;
    private TestServices                services;

    @Before
    public void setUp() {
        wasWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.getRoot().getAbsolutePath());
        output = new TestOutputCapture();
        output.startCapture();

        services = TestServices.create();
        services.settings().getUi().setColorEnabled(false);
        services.settings().getSecurity().setAllowOutsideProject(true);
    }

    @After
    public void tearDown() {
        output.stopCapture();
        System.setProperty("user.dir", wasWorkingDir);
    }

    @Test
    public void diffSaysItCouldNotCompareTheFiles() throws Exception {
        Files.writeString(project.getRoot().toPath().resolve("real.txt"), "x\n");

        int exit = services.command(DiffCommand.class).execute(new String[] {IMPOSSIBLE, "real.txt"});

        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Could not compare the files: ");
    }

    @Test
    public void patchSaysItCouldNotApplyThePatch() {
        int exit = services.command(PatchCommand.class).execute(new String[] {"--file", IMPOSSIBLE});

        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Could not apply the patch: ");
    }

    @Test
    public void notebookreadSaysItCouldNotReadTheNotebook() {
        int exit = services.command(NotebookReadCommand.class).execute(new String[] {IMPOSSIBLE});

        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Error reading notebook: ");
    }
}
