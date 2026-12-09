package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SemanticParametersTest {

    @Test
    void aFileCommandTakesTheFirstFileAndANumberAsItsLimit() {
        assertThat(SemanticParameters.forCommand("read the first 20 lines of src/Main.java", "read"))
            .containsEntry("file_path", "src/Main.java")
            .containsEntry("limit", 20);
    }

    @Test
    void aQuotedNameIsTheFileWhenNoPathIsRecognised() {
        assertThat(SemanticParameters.forCommand("open 'README'", "read")).containsEntry("file_path", "README");
    }

    @Test
    void aNumberTooLargeForALimitIsIgnored() {
        assertThat(SemanticParameters.forCommand("read 99999999999 lines of a.txt", "read")).doesNotContainKey("limit");
    }

    @Test
    void aSearchTakesAQuotedPatternAndASecondFileAsItsPath() {
        assertThat(SemanticParameters.forCommand("search for 'TODO' from a.txt in b.txt", "grep"))
            .containsEntry("pattern", "TODO")
            .containsEntry("path", "b.txt");
    }

    @Test
    void aSearchWithoutAQuotedPatternLooksForAKeyword() {
        assertThat(SemanticParameters.forCommand("find every class", "grep")).containsEntry("pattern", "class.*");
    }

    @Test
    void aShellRequestBecomesAWellKnownLineOrWhatFollowsTheLeadIn() {
        assertThat(SemanticParameters.forCommand("show disk space", "bash")).containsEntry("command", "df -h");
        assertThat(SemanticParameters.forCommand("execute make test", "bash")).containsEntry("command", "make test");
    }

    @Test
    void aListingTakesAQuotedDirectory() {
        assertThat(SemanticParameters.forCommand("show me 'src'", "ls")).containsEntry("path", "src");
    }

    @Test
    void anUnknownCommandTakesOnlyTheFile() {
        assertThat(SemanticParameters.forCommand("frob 'x' 3", "frob")).isEmpty();
    }
}
