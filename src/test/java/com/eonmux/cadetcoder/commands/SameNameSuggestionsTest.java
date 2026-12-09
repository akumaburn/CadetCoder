package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

public class SameNameSuggestionsTest {

    private static final ProjectTreeWalk TREE_WALK =
            new ProjectTreeWalk(new Configuration().getIndexing());

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final CommandLog log = new CommandLog((step, detail) -> { },
                                                  (operation, message) -> { },
                                                  (operation, message) -> { });
    private TestOutputCapture output;
    private Path              root;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        root   = folder.getRoot().toPath();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void pointsOutASameNamedFileElsewhere() throws IOException {
        create("sub/output.txt");

        new SameNameSuggestions(log, TREE_WALK).print(root.resolve("output.txt"), root);

        assertThat(output.getAllOutput())
                .contains("did you mean '." + File.separator + "sub" + File.separator + "output.txt'?")
                .contains("the supplied path is never rewritten");
    }

    @Test
    public void saysNothingWhenNoFileSharesTheName() throws IOException {
        create("sub/other.txt");

        new SameNameSuggestions(log, TREE_WALK).print(root.resolve("output.txt"), root);

        assertThat(output.getAllOutput()).doesNotContain("did you mean");
    }

    @Test
    public void skipsHiddenDirectories() throws IOException {
        create(".hidden/output.txt");

        new SameNameSuggestions(log, TREE_WALK).print(root.resolve("output.txt"), root);

        assertThat(output.getAllOutput()).doesNotContain("did you mean");
    }

    @Test
    public void searchesFromTheNearestDirectoryThatExists() throws IOException {
        create("sub/output.txt");

        new SameNameSuggestions(log, TREE_WALK).print(root.resolve("missing/deeper/output.txt"), root);

        assertThat(output.getAllOutput()).contains("did you mean");
    }

    @Test
    public void suggestsAtMostThreeFiles() throws IOException {
        create("a/output.txt");
        create("b/output.txt");
        create("c/output.txt");
        create("d/output.txt");

        new SameNameSuggestions(log, TREE_WALK).print(root.resolve("output.txt"), root);

        assertThat(output.getAllOutput().split("did you mean", -1)).hasSize(4);
    }

    private void create(String relative) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "x");
    }
}
