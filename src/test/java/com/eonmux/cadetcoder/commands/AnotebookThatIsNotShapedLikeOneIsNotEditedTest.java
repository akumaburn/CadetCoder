package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code notebookedit} on a file that holds JSON but not a notebook says so and leaves the file
 * as it was, rather than failing on the shape it did not expect.
 */
public class AnotebookThatIsNotShapedLikeOneIsNotEditedTest {

    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    private TestOutputCapture            output;
    private String                       wasWorkingDir;
    private TestServices                 services;

    @Before
    public void setUp() {
        wasWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.getRoot().getAbsolutePath());
        output = new TestOutputCapture();
        output.startCapture();

        services = TestServices.create();
        services.settings().getUi().setColorEnabled(false);
        services.settings().getSecurity().setAllowOutsideProject(true);
    }

    @After
    public void tearDown() {
        output.stopCapture();
        System.setProperty("user.dir", wasWorkingDir);
    }

    private int edit(String json, String... rest) throws Exception {
        Path notebook = project.getRoot().toPath().resolve("odd.ipynb");
        Files.writeString(notebook, json);
        String[] args = new String[rest.length + 1];
        args[0] = notebook.toString();
        System.arraycopy(rest, 0, args, 1, rest.length);
        return services.command(NotebookEditCommand.class).execute(args);
    }

    @Test
    public void aTopLevelArrayHasNoCellsToEdit() throws Exception {
        int exit = edit("[1, 2]", "cell-1", "x");

        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("No cells found in notebook");
    }

    @Test
    public void cellsThatAreNotAnArrayAreNoCells() throws Exception {
        int exit = edit("{\"cells\": {\"id\": \"a\"}}", "a", "x");

        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("No cells found in notebook");
    }

    @Test
    public void aCellThatIsNotAnObjectIsNotFoundForReplacement() throws Exception {
        int exit = edit("{\"cells\": [\"text\"]}", "cell-1", "x");

        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Cell not found: cell-1");
    }

    @Test
    public void aStrayCellDoesNotStopTheCellAfterItBeingReplaced() throws Exception {
        int exit = edit("{\"cells\": [\"text\", {\"id\": \"b\", \"cell_type\": \"code\", \"source\": []}]}",
                        "b", "new");

        assertThat(exit).isZero();
        assertThat(output.getAllOutput()).contains("Cell b updated successfully");
    }

    @Test
    public void aFlagWithoutItsValueIsNamed() throws Exception {
        int exit = edit("{\"cells\": []}", "cell-1", "--mode");

        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Flag --mode requires a value");
    }
}
