package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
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
 * {@code login logout github-copilot} must not report a credential gone while it is still there.
 *
 * <p>The command rendered one message for every unsuccessful outcome -- "No stored GitHub Copilot
 * credentials to remove" -- and returned 0. A delete that failed was therefore indistinguishable
 * from having nothing to delete, and the user walked away believing the machine was logged out
 * while a long-lived GitHub OAuth token was still on disk.</p>
 *
 * <p>The saved-API-key half of the same command was corrected earlier for exactly this reason.
 * This is the other half.</p>
 */
public class CopilotLogoutTellsTheTruthTest {

    @Rule
    public TemporaryFolder baseDir = new TemporaryFolder();

    private TestServices      services;
    private TestOutputCapture output;

    @Before
    public void setUp() {
        services = TestServices.create(baseDir.getRoot().toPath());
        services.settings().getUi().setColorEnabled(false);

        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.restore();
    }

    private Path blockTokenPath() throws IOException {
        Path blocked = baseDir.getRoot().toPath().resolve("copilot-auth.json");
        Files.createDirectories(blocked);
        Files.writeString(blocked.resolve("occupied.txt"), "in the way");
        return blocked;
    }

    @Test
    public void aLogoutThatCouldNotDeleteTheTokenSaysSo() throws IOException {
        Path blocked = blockTokenPath();

        int exitCode = services.command(LoginCommand.class).execute(new String[] {"logout", "github-copilot"});

        assertThat(output.getAllOutput())
                .as("the token is still on disk, so 'nothing to remove' is the wrong answer")
                .doesNotContain("No stored GitHub Copilot credentials to remove");
        assertThat(exitCode)
                .as("the credential was not removed, so this did not succeed")
                .isEqualTo(1);
        assertThat(Files.exists(blocked)).isTrue();
    }

    @Test
    public void aLogoutWithNothingStoredIsReportedAsSuchAndSucceeds() {
        int exitCode = services.command(LoginCommand.class).execute(new String[] {"logout", "github-copilot"});

        assertThat(output.getAllOutput()).contains("No stored GitHub Copilot credentials to remove");
        assertThat(exitCode).isEqualTo(0);
    }
}
