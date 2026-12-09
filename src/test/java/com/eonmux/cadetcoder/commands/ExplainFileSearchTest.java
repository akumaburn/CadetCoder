package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.context.FilePathResolver.ResolvedPath;
import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How an interactive {@code explain} finds the file it was meant to read when the path given names
 * none.
 */
public class ExplainFileSearchTest {

    private static final List<Path> FOUND = List.of(
            Paths.get("a/One.java"), Paths.get("a/Two.java"), Paths.get("b/Three.java"),
            Paths.get("b/Four.java"), Paths.get("c/Five.java"), Paths.get("c/Six.java"));

    private final Map<String, Object> context = new HashMap<>();
    private final List<String>        read    = new ArrayList<>();

    private final ExplainFileSearch search = new ExplainFileSearch(context, path -> {
        read.add(path);
        return StepResult.success("read " + path, context);
    }, new FilePathResolver(new ProjectTreeWalk(new Configuration().getIndexing())));

    @Test
    public void aMissingPathListsFiveAlternativesButOffersThemAll() {
        ResolvedPath resolved = ResolvedPath.ambiguous(Paths.get("Missing.java"), null, FOUND);

        StepResult result = search.reportMissing("Missing.java", resolved);

        assertThat(result.getOutput()).startsWith("File not found: Missing.java\nDid you mean one of these?\n")
                                       .contains("5. " + FOUND.get(4))
                                       .doesNotContain(FOUND.get(5).toString());
        assertThat(context).containsEntry("step", "select_file")
                           .containsEntry("matchingFiles", FOUND);
    }

    @Test
    public void aMissingPathWithoutAlternativesAsksWhetherToSearch() {
        ResolvedPath resolved = ResolvedPath.missing(Paths.get("Missing.java"), null);

        StepResult result = search.reportMissing("Missing.java", resolved);

        assertThat(result.getNextPrompt()).contains("Should I search for files matching this pattern?");
        assertThat(context).containsEntry("step", "search_file");
    }

    @Test
    public void anAnswerThatDoesNotAskForASearchCancels() {
        context.put("searchPattern", "Missing.java");

        StepResult result = search.searchFile("not now");

        assertThat(result.getOutput()).isEqualTo("Explanation cancelled");
        assertThat(read).isEmpty();
    }

    @Test
    public void noAnswerYetListsTheFilesAgain() {
        context.put("matchingFiles", FOUND.subList(0, 2));

        StepResult result = search.selectFile(null);

        assertThat(result.getOutput()).isEqualTo("Found multiple files:\n1. " + FOUND.get(0)
                                                 + "\n2. " + FOUND.get(1) + "\n");
        assertThat(result.getNextPrompt()).isEqualTo("Please select a valid file number or provide the full path.");
    }

    @Test
    public void aNumberedFileIsReadNext() {
        context.put("matchingFiles", FOUND);

        search.selectFile("3");

        assertThat(read).containsExactly(FOUND.get(2).toString());
    }

    @Test
    public void aChoiceNamingNoneOfTheFilesIsAnInvalidSelection() {
        context.put("matchingFiles", FOUND);

        StepResult result = search.selectFile(" Seven.java ");

        assertThat(result.getOutput()).isEqualTo("Invalid selection: Seven.java");
        assertThat(read).isEmpty();
    }
}
