package com.eonmux.cadetcoder.context;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which files under a project the index is given.
 *
 * <p>Locks the walk itself: nested directories are entered, hidden files and the tool's own
 * {@code .cadet} directory are not, and a file too large for the index or known to be binary is
 * left out. Credential files have their own test.</p>
 */
class IndexableFilesTest {

    @TempDir
    Path project;

    private static IndexableFiles files() {
        Configuration config = new Configuration();
        return new IndexableFiles(new ProjectTreeWalk(config.getIndexing()),
                                  new SecurityValidator(config.getSecurity()));
    }

    @Test
    void textFilesAreFoundInNestedDirectories() throws IOException {
        Path nested = Files.createDirectories(project.resolve("src/main"));
        Files.writeString(project.resolve("README.md"), "readme");
        Files.writeString(nested.resolve("App.java"), "class App {}");

        List<File> found = files().under(project.toFile());

        assertThat(found).extracting(File::getName).containsExactlyInAnyOrder("README.md", "App.java");
    }

    @Test
    void hiddenFilesAndTheToolsOwnDirectoryAreLeftOut() throws IOException {
        Files.writeString(project.resolve(".hidden.txt"), "hidden");
        Path cadet = Files.createDirectories(project.resolve(".cadet"));
        Files.writeString(cadet.resolve("notes.md"), "the tool's own");
        Files.writeString(project.resolve("kept.txt"), "kept");

        List<File> found = files().under(project.toFile());

        assertThat(found).extracting(File::getName).containsExactly("kept.txt");
    }

    @Test
    void aFileLargerThanTheIndexHoldsIsLeftOut() throws IOException {
        Files.writeString(project.resolve("huge.txt"),
                          "x".repeat((int) ContextEngine.MAX_CONTEXT_FILE_BYTES + 1));
        Files.writeString(project.resolve("small.txt"), "small");

        List<File> found = files().under(project.toFile());

        assertThat(found).extracting(File::getName).containsExactly("small.txt");
    }

    @Test
    void aBinaryFileIsLeftOut() throws IOException {
        Files.write(project.resolve("App.class"), new byte[] {(byte) 0xCA, (byte) 0xFE, 0, 0, 0, 1, 0});
        Files.writeString(project.resolve("App.java"), "class App {}");

        List<File> found = files().under(project.toFile());

        assertThat(found).extracting(File::getName).containsExactly("App.java");
    }

    @Test
    void aPathThatIsNotADirectoryYieldsNothing() throws IOException {
        Path file = Files.writeString(project.resolve("plain.txt"), "plain");

        List<File> found = files().under(file.toFile());

        assertThat(found).isEmpty();
    }
}
