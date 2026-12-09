package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

public class RefactorFileChoiceTest {

    private static final StepResult PROCEEDED = StepResult.success("proceeded", new HashMap<>());

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final RefactorFileChoice   choice  = new RefactorFileChoice(new ProjectTreeWalk(new Configuration().getIndexing()));
    private final Map<String, Object>  context = new HashMap<>();
    private final Supplier<StepResult> proceed = () -> PROCEEDED;

    @Test
    public void withNoArgumentsThePersonIsAskedForAFile() {
        StepResult result = choice.start(new String[0], context, proceed);

        assertThat(result.getOutput()).isEqualTo("No file specified for refactoring");
        assertThat(context).containsEntry("step", "get_file");
    }

    @Test
    public void anExistingFileWithInstructionsProceedsToReading() throws Exception {
        File file = folder.newFile("Old.java");

        StepResult result = choice.start(new String[] {file.getPath(), "rename", "x"}, context, proceed);

        assertThat(result).isSameAs(PROCEEDED);
        assertThat(context).containsEntry("filePath", file.getAbsolutePath())
                           .containsEntry("step", "read_file");
        assertThat((String[]) context.get("refactorInstructions")).containsExactly("rename", "x");
    }

    @Test
    public void aMissingFileOffersASearch() {
        StepResult result = choice.start(new String[] {"NoSuchFile.java"}, context, proceed);

        assertThat(result.getOutput()).isEqualTo("File not found: NoSuchFile.java");
        assertThat(context).containsEntry("searchPattern", "NoSuchFile.java")
                           .containsEntry("step", "search_file");
    }

    @Test
    public void aNamedFileThatExistsIsTakenAndInstructionsAreAskedFor() throws Exception {
        File file = folder.newFile("Named.java");

        StepResult result = choice.fromAnswer("  " + file.getPath() + "  ", context);

        assertThat(result.getOutput()).isEqualTo("File found: Named.java");
        assertThat(context).containsEntry("step", "get_instructions");
    }

    @Test
    public void noNamedFileCancelsWithHowToRetry() {
        StepResult result = choice.fromAnswer(" ", context);

        assertThat(result.getOutput()).isEqualTo("No file provided, refactoring cancelled. "
                                                 + "Re-run 'refactor' with an exact, existing file path to retry.");
    }

    @Test
    public void aDeclinedSearchCancelsNamingWhatWasNotFound() {
        context.put("searchPattern", "Gone.java");

        StepResult result = choice.search("no", context, proceed);

        assertThat(result.getOutput()).isEqualTo("File not found and search declined for: Gone.java. "
                                                 + "Re-run 'refactor' with an exact, existing file path to retry.");
    }

    @Test
    public void aMatchIsSelectedByItsNumber() throws Exception {
        File first  = folder.newFile("A.java");
        File second = folder.newFile("B.java");
        context.put("matchingFiles", List.of(first, second));

        StepResult result = choice.select("2", context, proceed);

        assertThat(result.getOutput()).isEqualTo("File selected: B.java");
        assertThat(context).containsEntry("filePath", second.getAbsolutePath());
    }

    @Test
    public void aMatchIsSelectedByTheEndOfItsPath() throws Exception {
        File first  = folder.newFile("A.java");
        File second = folder.newFile("B.java");
        context.put("matchingFiles", List.of(first, second));
        context.put("refactorInstructions", new String[] {"inline"});

        StepResult result = choice.select("B.java", context, proceed);

        assertThat(result).isSameAs(PROCEEDED);
        assertThat(context).containsEntry("filePath", second.getAbsolutePath());
    }

    @Test
    public void aNumberOutOfRangeIsAnInvalidSelection() throws Exception {
        context.put("matchingFiles", List.of(folder.newFile("A.java")));

        StepResult result = choice.select("3", context, proceed);

        assertThat(result.getOutput()).isEqualTo("Invalid selection: 3");
        assertThat(result.isComplete()).isFalse();
    }

    @Test
    public void noSelectionCancels() {
        StepResult result = choice.select(null, context, proceed);

        assertThat(result.getOutput()).startsWith("No file selection provided, refactoring cancelled.");
    }
}
