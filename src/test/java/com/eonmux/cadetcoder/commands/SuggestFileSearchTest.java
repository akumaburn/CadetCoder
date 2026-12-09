package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How {@code suggest} finds the file it was asked about.
 */
public class SuggestFileSearchTest {

    private static final List<Path> FOUND =
            List.of(Paths.get("/project/src/One.java"), Paths.get("/project/src/Two.java"));

    @Rule
    public TemporaryFolder folder = new ProjectFolder();

    private final Map<String, Object> context = new HashMap<>();
    private final List<String>        read    = new ArrayList<>();

    private final SuggestFileSearch search = new SuggestFileSearch(context, path -> {
        read.add(path);
        return StepResult.success("read " + path, context);
    }, new ProjectTreeWalk(new Configuration().getIndexing()));

    @Test
    public void anExistingFileIsReadByItsAbsolutePath() throws Exception {
        File file = folder.newFile("Present.java");

        search.locate(file.getPath());

        assertThat(read).containsExactly(file.getAbsolutePath());
    }

    @Test
    public void aMissingFileOnTheCommandLineAsksWhetherToSearchForThePattern() {
        StepResult result = search.locate("NoSuchFile.java");

        assertThat(result.getOutput()).isEqualTo("File not found: NoSuchFile.java");
        assertThat(result.getNextPrompt())
                .isEqualTo("The file 'NoSuchFile.java' was not found. Should I search for files matching this pattern?");
        assertThat(context).containsEntry("searchPattern", "NoSuchFile.java")
                           .containsEntry("step", "search_file");
    }

    @Test
    public void aMissingFileInAnAnswerAsksWhetherToSearchForIt() {
        StepResult result = search.locateAnswer("  NoSuchFile.java ");

        assertThat(result.getOutput()).isEqualTo("File not found");
        assertThat(result.getNextPrompt()).isEqualTo("The file 'NoSuchFile.java' was not found. Should I search for it?");
        assertThat(context).containsEntry("searchPattern", "NoSuchFile.java");
    }

    @Test
    public void aBlankAnswerCancels() {
        StepResult result = search.locateAnswer("  ");

        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).isEqualTo("No file provided, suggestions cancelled");
    }

    @Test
    public void aDeclinedSearchCancels() {
        context.put("searchPattern", "NoSuchFile.java");

        StepResult result = search.searchFile("no");

        assertThat(result.getOutput()).isEqualTo("Suggestions cancelled");
        assertThat(read).isEmpty();
    }

    @Test
    public void aChoiceWithoutSearchResultsFails() {
        StepResult result = search.selectFile("1");

        assertThat(result.getOutput()).isEqualTo("Error: no matching files available for selection");
    }

    @Test
    public void noChoiceCancels() {
        StepResult result = search.selectFile(null);

        assertThat(result.getOutput()).isEqualTo("No file selection provided, suggestions cancelled");
    }

    @Test
    public void aNumberedSearchResultIsReadNext() {
        context.put("matchingFiles", FOUND);

        search.selectFile("1");

        assertThat(read).containsExactly(FOUND.get(0).toString());
    }

    @Test
    public void aChoiceNamingNoSearchResultIsAnInvalidSelection() {
        context.put("matchingFiles", FOUND);

        StepResult result = search.selectFile("Three.java");

        assertThat(result.getOutput()).isEqualTo("Invalid selection: Three.java");
        assertThat(read).isEmpty();
    }
}
