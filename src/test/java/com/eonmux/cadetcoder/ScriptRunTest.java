package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;

public class ScriptRunTest {

    private final TestServices services = TestServices.create();

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void aScriptThatCannotBeReadFails() {
        assertThat(new ScriptRun(services.registry()).run(new File(folder.getRoot(), "missing.txt")))
                .isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Failed to execute script:");
    }

    @Test
    public void commentsAndBlankLinesAreSkippedAndEachCommandIsAnnounced() throws IOException {
        File script = folder.newFile("script.txt");
        Files.writeString(script.toPath(), "# a note\n\n/help\n");

        int exitCode = new ScriptRun(services.registry()).run(script);

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput())
                .contains("Executing command: /help")
                .doesNotContain("Executing command: # a note")
                .contains("Script execution completed.");
    }
}
