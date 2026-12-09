package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.LoggingConfig;
import com.eonmux.cadetcoder.context.FilePathResolver.ResolvedPath;
import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.error.FailureReporter;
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
 * How {@code analyze} finds the file it was meant to read when the path given names none.
 */
public class AnalyzeFileSearchTest {

    private static final List<Path> FOUND =
            List.of(Paths.get("src/One.java"), Paths.get("src/Two.java"));

    private final Map<String, Object> context = new HashMap<>();
    private final List<String>        read    = new ArrayList<>();

    private final AnalyzeFileSearch search = new AnalyzeFileSearch(context, path -> {
        read.add(path);
        return StepResult.success("read " + path, context);
    }, new FilePathResolver(new ProjectTreeWalk(new Configuration().getIndexing())),
       new FailureReporter(new LoggingConfig()));

    @Test
    public void aMissingPathWithAlternativesListsThemAndWaitsForAChoice() {
        ResolvedPath resolved = ResolvedPath.ambiguous(Paths.get("Missing.java"), null, FOUND);

        StepResult result = search.reportMissing("Missing.java", resolved);

        assertThat(result.getOutput()).isEqualTo("File not found: Missing.java\nDid you mean one of these?\n"
                                                 + "1. " + FOUND.get(0) + "\n2. " + FOUND.get(1) + "\n");
        assertThat(context).containsEntry("step", "select_alternative");
    }

    @Test
    public void aMissingPathWithoutAlternativesAsksWhetherToSearch() {
        ResolvedPath resolved = ResolvedPath.missing(Paths.get("Missing.java"), null);

        StepResult result = search.reportMissing("Missing.java", resolved);

        assertThat(result.getNextPrompt()).contains("Should I search for files matching this pattern?");
        assertThat(context).containsEntry("step", "search_file")
                           .containsEntry("searchPattern", "Missing.java");
    }

    @Test
    public void aNumberedAlternativeIsReadNext() {
        context.put("alternatives", FOUND);

        search.selectAlternative("2");

        assertThat(read).containsExactly(FOUND.get(1).toString());
    }

    @Test
    public void anAlternativeChosenWhileNoneWereOfferedIsAnInvalidSelection() {
        StepResult result = search.selectAlternative("1");

        assertThat(result.getOutput()).isEqualTo("Invalid selection: 1");
        assertThat(read).isEmpty();
    }

    @Test
    public void noAnswerYetKeepsWaitingForTheChoice() {
        assertThat(search.selectAlternative(null).getOutput()).isEqualTo("Waiting for file selection");
        assertThat(search.selectFile(null).getOutput()).isEqualTo("Waiting for file selection");
    }

    @Test
    public void aFileChosenByPathFromTheSearchResultsIsReadNext() {
        context.put("matchingFiles", FOUND);

        search.selectFile("  Two.java ");

        assertThat(read).containsExactly(FOUND.get(1).toString());
    }

    @Test
    public void aChoiceNamingNoneOfTheSearchResultsIsAnInvalidSelection() {
        context.put("matchingFiles", FOUND);

        StepResult result = search.selectFile("7");

        assertThat(result.getOutput()).isEqualTo("Invalid selection: 7");
        assertThat(read).isEmpty();
    }

    @Test
    public void declinedConfirmationCancelsWithoutSearching() {
        context.put("searchPattern", "Missing.java");

        StepResult result = search.searchFile("no, don't search");

        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).isEqualTo("Analysis cancelled");
    }

    @Test
    public void aRefusalInPlaceOfAFileNameCancels() {
        StepResult result = search.searchFile("cancel");

        assertThat(result.getOutput()).isEqualTo("Analysis cancelled");
    }

    @Test
    public void onlyAnExactNegativeCancelsWhereAFileNameIsExpected() {
        assertThat(AnalyzeFileSearch.isNegative("no")).isTrue();
        assertThat(AnalyzeFileSearch.isNegative("No, thanks")).isTrue();
        assertThat(AnalyzeFileSearch.isNegative("notes.md")).isFalse();
        assertThat(AnalyzeFileSearch.isNegative(null)).isFalse();
    }
}
