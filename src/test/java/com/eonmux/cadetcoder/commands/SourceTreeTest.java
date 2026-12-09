package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The outline of the project {@code edit} shows the model.
 */
public class SourceTreeTest {

    private static final ProjectTreeWalk TREE_WALK =
            new ProjectTreeWalk(new Configuration().getIndexing());

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void namesEachDirectoryAndFileRelativeToTheRoot() throws IOException {
        Path root = folder.getRoot().toPath();
        Files.createDirectories(root.resolve("src"));
        Files.writeString(root.resolve("src/Main.java"), "class Main {}");

        String tree = SourceTree.of(root, TREE_WALK);

        assertThat(tree).contains("- src/\n").contains("- src/Main.java\n");
    }

    @Test
    public void leavesOutHiddenFilesAndPrunedDirectories() throws IOException {
        Path root = folder.getRoot().toPath();
        Files.writeString(root.resolve(".secret"), "x");
        Files.createDirectories(root.resolve("node_modules"));
        Files.writeString(root.resolve("node_modules/lib.js"), "x");
        Files.writeString(root.resolve("visible.txt"), "x");

        String tree = SourceTree.of(root, TREE_WALK);

        assertThat(tree).contains("- visible.txt\n")
                        .doesNotContain(".secret")
                        .doesNotContain("node_modules");
    }

    @Test
    public void saysItWasCutShortPastAHundredFiles() throws IOException {
        Path root = folder.getRoot().toPath();
        for (int i = 0; i < 101; i++) {
            Files.writeString(root.resolve("file" + i + ".txt"), "x");
        }

        String tree = SourceTree.of(root, TREE_WALK);

        assertThat(tree).endsWith("\n... (truncated - too many files)\n");
        assertThat(tree.lines().filter(line -> line.startsWith("- file")).count()).isEqualTo(100);
    }

    @Test
    public void saysWhyWhenTheRootCannotBeWalked() {
        Path missing = folder.getRoot().toPath().resolve("absent");

        String tree = SourceTree.of(missing, TREE_WALK);

        assertThat(tree).startsWith("Error retrieving source tree: ");
    }
}
