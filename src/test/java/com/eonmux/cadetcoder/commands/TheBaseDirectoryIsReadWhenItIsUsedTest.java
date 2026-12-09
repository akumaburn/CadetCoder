package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.catalog.ModelsDevProvider;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What lives under the base directory is looked for under the base directory as it stands.
 *
 * <p>{@code config baseDir <value>} moves the base directory during a session. The Copilot login
 * and the model catalogue's copy of models.dev live under it, and every command that touches the
 * login has to look in the same place: a login written under one directory and looked for under
 * another reads as no login at all, and a logout that removes the token from the wrong one leaves
 * the credential on the machine.</p>
 */
public class TheBaseDirectoryIsReadWhenItIsUsedTest {

    @Rule
    public TemporaryFolder folders = new TemporaryFolder();

    private TestServices      services;
    private Path              moved;
    private TestOutputCapture output;

    @Before
    public void setUp() throws IOException {
        services = TestServices.create(folders.newFolder("first").toPath());
        services.settings().getUi().setColorEnabled(false);
        moved  = folders.newFolder("moved").toPath();
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.restore();
    }

    /** Moves the base directory, as {@code config baseDir} does mid-session. */
    private void moveTheBaseDirectory() {
        services.settings().setBaseDir(moved.toString());
    }

    @Test
    public void copilotAndLoginAgreeOnTheLoginAfterTheBaseDirectoryMoves() throws IOException {
        CopilotCommand copilot = services.command(CopilotCommand.class);
        LoginCommand   login   = services.command(LoginCommand.class);
        moveTheBaseDirectory();
        Path token = moved.resolve("copilot-auth.json");
        Files.writeString(token, "{\"github_oauth_token\":\"gho_pretend\"}");

        output.startCapture();
        int status = copilot.execute(new String[] {"status"});
        login.execute(new String[] {"status"});
        String before = output.getAllOutput();
        output.restore();

        assertThat(status).as(before).isZero();
        assertThat(before).contains("GitHub Copilot is authenticated.")
                          .containsPattern("github-copilot.*authenticated \\(device flow\\)");

        output.startCapture();
        int logout = copilot.execute(new String[] {"logout"});
        login.execute(new String[] {"status"});
        String after = output.getAllOutput();
        output.restore();

        assertThat(logout).isZero();
        assertThat(token).as("the logout removed the login the other command reads").doesNotExist();
        assertThat(after).containsPattern("github-copilot.*not logged in");
    }

    @Test
    public void copilotLoginStoresItsTokenUnderTheBaseDirectoryAsItNowStands() throws IOException {
        // Something other than a file where the token goes under the new directory: a login that
        // looks there refuses before GitHub is asked, and one that looks under the old directory
        // goes on to ask GitHub, which a test cannot reach.
        Files.createDirectories(moved.resolve("copilot-auth.json"));
        CopilotCommand copilot = new CopilotCommand(services.services()::baseDir,
                                                    services.completions(), services.copilot());
        moveTheBaseDirectory();

        output.startCapture();
        int exitCode = copilot.execute(new String[] {"login"});
        String shown = output.getAllOutput();
        output.restore();

        assertThat(exitCode).isEqualTo(1);
        assertThat(shown).contains("something other than a file is there")
                         .doesNotContain("GitHub is not reachable");
    }

    @Test
    public void theModelCatalogueIsReadFromTheBaseDirectoryAsItStandsWhenFirstAsked()
            throws IOException {
        moveTheBaseDirectory();
        PinnedCatalog.pin(moved, Map.of("only-under-the-moved-directory", new ModelsDevProvider()));
        Files.setLastModifiedTime(moved.resolve("cache").resolve("models.json"),
                                  FileTime.from(services.clock().instant()));

        assertThat(services.directory().catalog().getProvider("only-under-the-moved-directory"))
                .isNotNull();
    }
}
