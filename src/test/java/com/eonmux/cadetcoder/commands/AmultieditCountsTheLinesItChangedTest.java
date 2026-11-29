package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.PermissionMode;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code multiedit} says it changed is what it changed.
 *
 * <p><b>The defect</b>: the count compared the two versions line by line at the same position, so
 * every line after an insertion counted as changed. A recorded run added six comment lines to the
 * top of a script and was told 376 lines changed.</p>
 */
public class AmultieditCountsTheLinesItChangedTest {

    @Rule
    public TemporaryFolder folder = new ProjectFolder();

    private TestOutputCapture output;

    @Before
    public void startWithNothingRead() {
        ReadBeforeEdit.forgetEverything();
        // The count is the subject, not who approves the edit, so nobody is asked.
        PermissionModes.choose(PermissionMode.ALLOW);
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void releaseOutput() {
        output.stopCapture();
        ReadBeforeEdit.forgetEverything();
        PermissionModes.choose(null);
    }

    @Test
    public void alineAddedNearTheTopIsOneLineAdded() throws IOException {
        StringBuilder body = new StringBuilder("# header\n");
        for (int line = 1; line <= 50; line++) {
            body.append("echo ").append(line).append('\n');
        }
        Path file = folder.newFile("script.sh").toPath();
        Files.writeString(file, body.toString());
        ReadBeforeEdit.sawContents(file);

        int exitCode = ModelDispatch.run("multiedit", () -> new MultiEditCommand().execute(
                new String[] {
                        file.toString(),
                        "EDIT_START\nOLD: # header\nNEW: # header\n# needs DROP privileges\n"
                        + "REPLACE_ALL: false\nEDIT_END"}));

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput()).contains("Lines changed: 1 added, 0 removed");
        assertThat(Files.readString(file)).startsWith("# header\n# needs DROP privileges\necho 1\n");
    }
}
