package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.eclipse.jgit.api.errors.NoHeadException;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class PreStageCheckTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final GitIntegration    git = mock(GitIntegration.class);
    private       TestOutputCapture output;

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
    public void aFileNamedLikeASecretIsWarnedAbout() throws Exception {
        Path env = Files.writeString(folder.getRoot().toPath().resolve(".env"), "PLAIN=1\n");
        when(git.pathsStageAllWouldAdd()).thenReturn(List.of(env));

        PreStageCheck.surface(git);

        assertThat(output.getAllOutput()).contains("Sensitive-looking file will be staged:", ".env");
    }

    @Test
    public void contentThatLooksLikeACredentialIsWarnedAboutWithoutItsValue() throws Exception {
        Path config = Files.writeString(folder.getRoot().toPath().resolve("settings.txt"),
                                        "api_key=s3cr3t-value\n");
        when(git.pathsStageAllWouldAdd()).thenReturn(List.of(config));

        PreStageCheck.surface(git);

        assertThat(output.getAllOutput()).contains("Possible secret detected in:", "settings.txt");
        assertThat(output.getAllOutput()).doesNotContain("s3cr3t-value");
    }

    @Test
    public void aLargeFileIsWarnedAbout() throws Exception {
        Path big = Files.write(folder.getRoot().toPath().resolve("blob.bin"), new byte[5 * 1024 * 1024]);
        when(git.pathsStageAllWouldAdd()).thenReturn(List.of(big));

        PreStageCheck.surface(git);

        assertThat(output.getAllOutput()).contains("Large file will be staged:", "blob.bin", "(5 MB)");
    }

    @Test
    public void anOrdinaryFileGetsNoWarning() throws Exception {
        Path code = Files.writeString(folder.getRoot().toPath().resolve("Main.java"), "class Main {}\n");
        when(git.pathsStageAllWouldAdd()).thenReturn(List.of(code));

        PreStageCheck.surface(git);

        assertThat(output.getAllOutput()).contains("will be staged.").doesNotContain("Main.java");
    }

    @Test
    public void aMissingFileIsSkippedRatherThanStoppingTheCheck() throws Exception {
        Path gone = folder.getRoot().toPath().resolve("gone.txt");
        Path env  = Files.writeString(folder.getRoot().toPath().resolve(".env"), "PLAIN=1\n");
        when(git.pathsStageAllWouldAdd()).thenReturn(List.of(gone, env));

        PreStageCheck.surface(git);

        assertThat(output.getAllOutput()).contains(".env");
    }

    @Test
    public void anUnreadableStatusSaysTheFilesWereNotChecked() throws Exception {
        when(git.pathsStageAllWouldAdd()).thenThrow(new NoHeadException("no HEAD"));

        PreStageCheck.surface(git);

        assertThat(output.getAllOutput()).contains("could not be listed");
    }
}
