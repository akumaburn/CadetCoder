package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * The file blocks of an {@code edit} reply, written to the project.
 */
public class FileBlocksTest {

    @Rule
    public TemporaryFolder project = new ProjectFolder();

    private TestOutputCapture output;
    private FileBlocks        blocks;

    @Before
    public void captureOutput() {
        TestServices services = TestServices.create();
        blocks = new FileBlocks(services.tasks().resolver(),
                                new FileQuestion(services.services().safeguards()),
                                services.services().session(), services.reads());
        output = new TestOutputCapture();
    }

    @After
    public void restoreOutput() {
        output.restore();
    }

    @Test
    public void aBlockWithoutMarkersIsTheWholeFile() throws IOException {
        Path file = fileSaying("Notes.txt", "old\n");

        List<String> written = blocks.applyAll("File: Notes.txt\n```\nnew content\n```");

        assertThat(written).containsExactly("Notes.txt");
        assertThat(Files.readString(file, StandardCharsets.UTF_8)).isEqualTo("new content");
        assertThat(output.getAllOutput()).contains("Applied changes to Notes.txt");
    }

    @Test
    public void searchReplaceBlocksChangeOnlyTheLinesTheyName() throws IOException {
        Path file = fileSaying("Main.java", "class Main {\n    int x = 1;\n    int y = 2;\n}\n");

        List<String> written = blocks.applyAll("File: Main.java\n```java\n"
                + "<<<<<<< SEARCH\n    int x = 1;\n=======\n    int x = 3;\n>>>>>>> REPLACE\n```");

        assertThat(written).containsExactly("Main.java");
        assertThat(Files.readString(file, StandardCharsets.UTF_8))
                .isEqualTo("class Main {\n    int x = 3;\n    int y = 2;\n}\n");
    }

    @Test
    public void aTruncatedMarkerBlockIsNotWritten() throws IOException {
        Path file = fileSaying("Main.java", "class Main {}\n");

        List<String> written = blocks.applyAll("File: Main.java\n```java\n"
                + "<<<<<<< SEARCH\nclass Main {}\n```");

        assertThat(written).isEmpty();
        assertThat(Files.readString(file, StandardCharsets.UTF_8)).isEqualTo("class Main {}\n");
        assertThat(output.getAllOutput()).contains("truncated/malformed SEARCH/REPLACE block")
                                         .contains("No file changes detected in AI response.");
    }

    @Test
    public void aSearchThatMissesLeavesTheFileAlone() throws IOException {
        Path file = fileSaying("Main.java", "class Main {}\n");

        List<String> written = blocks.applyAll("File: Main.java\n```java\n"
                + "<<<<<<< SEARCH\nclass Other {}\n=======\nclass Renamed {}\n>>>>>>> REPLACE\n```");

        assertThat(written).isEmpty();
        assertThat(Files.readString(file, StandardCharsets.UTF_8)).isEqualTo("class Main {}\n");
        assertThat(output.getAllOutput()).contains("Could not apply the edit to Main.java");
    }

    @Test
    public void aNewFileGetsItsDirectories() throws IOException {
        List<String> written = blocks.applyAll("File: docs/guide/Intro.md\n```\n# Intro\n```");

        assertThat(written).containsExactly("docs/guide/Intro.md");
        Path created = project.getRoot().toPath().resolve("docs/guide/Intro.md");
        assertThat(Files.readString(created, StandardCharsets.UTF_8)).isEqualTo("# Intro");
    }

    /**
     * A file whose permission cannot be decided is not written, and the other blocks of the reply
     * are still applied: the edit is never left half-done with nothing saved.
     */
    @Test
    public void aFileWhosePermissionCannotBeDecidedIsSkippedAndTheRestAreWritten() throws IOException {
        TestServices services = TestServices.create();
        FileQuestion question = spy(new FileQuestion(services.services().safeguards()));
        doThrow(new IllegalStateException("the grants could not be read"))
                .when(question).decideWrite(eq("edit"),
                        argThat(path -> path != null && path.getFileName().toString().equals("Broken.txt")));
        FileBlocks guarded = new FileBlocks(services.tasks().resolver(), question,
                                            services.services().session(), services.reads());
        Path broken = fileSaying("Broken.txt", "old\n");
        Path kept   = fileSaying("Kept.txt", "old\n");

        List<String> written = guarded.applyAll("File: Broken.txt\n```\nnew\n```\n\n"
                                                + "File: Kept.txt\n```\nnew\n```");

        assertThat(written).containsExactly("Kept.txt");
        assertThat(Files.readString(broken, StandardCharsets.UTF_8)).isEqualTo("old\n");
        assertThat(Files.readString(kept, StandardCharsets.UTF_8)).isEqualTo("new");
        assertThat(output.getAllOutput()).contains("the grants could not be read");
    }

    private Path fileSaying(String name, String text) throws IOException {
        Path file = project.getRoot().toPath().resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }
}
