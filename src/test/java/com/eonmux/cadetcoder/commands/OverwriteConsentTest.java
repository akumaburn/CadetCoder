package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.SecurityConfig;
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

public class OverwriteConsentTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final SecurityConfig security = new Configuration().getSecurity();
    private TestOutputCapture                  output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void questionSaysWhatTheFileHoldsAndWhatReplacesIt() throws IOException {
        Path file = Files.writeString(folder.getRoot().toPath().resolve("a.txt"), "one\ntwo\n");

        String question = OverwriteConsent.question(file, "x\ny\nz");

        assertThat(question).isEqualTo("Overwrite " + file + ", which holds 2 lines, with 3 lines?");
    }

    @Test
    public void questionAdmitsAFileItCannotCount() {
        Path missing = folder.getRoot().toPath().resolve("missing.txt");

        String question = OverwriteConsent.question(missing, "x");

        assertThat(question).contains("which holds contents that could not be counted");
    }

    @Test
    public void questionNamesContentStillToBeTypedIn() throws IOException {
        Path file = Files.writeString(folder.getRoot().toPath().resolve("a.txt"), "one\n");

        assertThat(OverwriteConsent.question(file, null)).endsWith("with content to be typed in?");
    }

    @Test
    public void forceIsConsentWithoutAsking() {
        security.setRequireConfirmation(true);
        Path file = folder.getRoot().toPath().resolve("a.txt");

        boolean given = OverwriteConsent.isGiven(file, new WriteRequest("a.txt", "x", false, true),
                                                 security);

        assertThat(given).isTrue();
        assertThat(output.getAllOutput()).doesNotContain("File already exists");
    }

    @Test
    public void noConfirmationRequiredIsConsentWithoutAsking() {
        security.setRequireConfirmation(false);
        Path file = folder.getRoot().toPath().resolve("a.txt");

        boolean given = OverwriteConsent.isGiven(file, new WriteRequest("a.txt", "x", false, false),
                                                 security);

        assertThat(given).isTrue();
        assertThat(output.getAllOutput()).doesNotContain("File already exists");
    }
}
