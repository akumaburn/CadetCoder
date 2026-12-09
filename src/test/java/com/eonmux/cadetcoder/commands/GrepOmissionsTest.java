package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.AnsiStripper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/** What a search says about what it did not look at. */
class GrepOmissionsTest {

    private TestOutputCapture output;

    private final GrepOmissions omissions = new GrepOmissions(new SecurityValidator(new Configuration().getSecurity()));

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    private String reported() {
        omissions.report(TestServices.create().command(GrepCommand.class));
        return AnsiStripper.strip(output.getAllOutput());
    }

    private static Path file(String name) {
        return Paths.get(name).toAbsolutePath();
    }

    @Test
    void aSearchThatMissedNothingSaysNothing() {
        assertThat(reported()).isEmpty();
    }

    @Test
    void oneUnreadableFileIsNamedInTheSingular() {
        omissions.unsearchableFile(file("locked.txt"));

        assertThat(reported()).contains("1 file could not be read and was skipped: locked.txt");
    }

    @Test
    void moreThanFiveNamesAreCutToACount() {
        for (int i = 1; i <= 7; i++) {
            omissions.unsearchableFile(file("f" + i + ".txt"));
        }

        assertThat(reported())
                .contains("7 files could not be read and were skipped: f1.txt, f2.txt, f3.txt, f4.txt, f5.txt, and 2 more");
    }

    @Test
    void eachKindOfOmissionHasItsOwnLine() {
        omissions.decodedLossily(file("latin1.txt"));
        omissions.unsearchableDirectory(file("private"));
        omissions.prunedDirectory(file(".github"));
        omissions.refusedUnsafePath(file("link"));

        assertThat(reported())
                .contains("1 file is not valid UTF-8, decoded with replacement characters: latin1.txt")
                .contains("1 directory could not be read and was not searched: private")
                .contains("1 directory is hidden or excluded and was not searched: .github "
                          + "(name one in --include to search it anyway)")
                .contains("1 file skipped because it resolves outside what a search may read: link");
    }

    @Test
    void aSkippedDotenvFilePointsAtTheReadThatShowsIt() {
        omissions.refusedCredentialFile(file(".env"));

        assertThat(reported())
                .contains("1 credential file was skipped: .env")
                .contains("'read' shows a .env file with its values hidden");
    }
}
