package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code write} does around the file it replaces: makes the folders, announces a large write
 * and lets the user stop it, leaving the target untouched.
 */
public class StoppableWriteTest {

    /** Just over the size at which a write is announced and can be stopped. */
    private static final int LARGE = 1024 * 1024 + 1;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final List<String> steps = new ArrayList<>();
    private final CommandLog   log   = new CommandLog((step, detail) -> steps.add(step),
                                                      (operation, message) -> { },
                                                      (operation, failure) -> { });
    private TestOutputCapture  output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void writesTheContentAndLeavesNoStagingFile() throws IOException {
        Path target = folder.getRoot().toPath().resolve("notes.txt");

        boolean written = new StoppableWrite(log, () -> false).write(target, "héllo");

        assertThat(written).isTrue();
        assertThat(Files.readString(target)).isEqualTo("héllo");
        assertThat(filesIn(folder.getRoot().toPath())).containsExactly("notes.txt");
    }

    @Test
    public void createsMissingParentDirectories() throws IOException {
        Path target = folder.getRoot().toPath().resolve("a/b/notes.txt");

        new StoppableWrite(log, () -> false).write(target, "x");

        assertThat(Files.readString(target)).isEqualTo("x");
        assertThat(steps).contains("Creating directories");
    }

    @Test
    public void aSmallWriteIsNeverAskedToStop() throws IOException {
        Path target = Files.writeString(folder.getRoot().toPath().resolve("notes.txt"), "old");

        boolean written = new StoppableWrite(log, () -> true).write(target, "new");

        assertThat(written).isTrue();
        assertThat(Files.readString(target)).isEqualTo("new");
    }

    @Test
    public void writesLargeContentInChunksAndSaysSo() throws IOException {
        Path target = folder.getRoot().toPath().resolve("big.txt");

        boolean written = new StoppableWrite(log, () -> false).write(target, "a".repeat(LARGE));

        assertThat(written).isTrue();
        assertThat(Files.size(target)).isEqualTo(LARGE);
        assertThat(steps).contains("Large file detected");
        assertThat(output.getAllOutput()).contains("Writing large file (1MB)");
    }

    @Test
    public void leavesTheFileUntouchedWhenStoppedDuringALargeWrite() throws IOException {
        Path target = Files.writeString(folder.getRoot().toPath().resolve("big.txt"), "original");

        boolean written = new StoppableWrite(log, () -> true).write(target, "a".repeat(LARGE));

        assertThat(written).isFalse();
        assertThat(Files.readString(target)).isEqualTo("original");
        assertThat(filesIn(folder.getRoot().toPath())).containsExactly("big.txt");
        assertThat(steps).contains("File writing");
        assertThat(output.getAllOutput()).contains("Operation interrupted by user");
    }

    private static List<String> filesIn(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(file -> file.getFileName().toString()).toList();
        }
    }
}
