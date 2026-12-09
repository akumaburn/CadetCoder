package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FuzzyParametersTest {

    private static final ParsingContext CONTEXT = new ParsingContext.Builder("check config/app.yaml").build();

    @Test
    void theFirstFileInTheTextIsTheTarget() {
        assertThat(FuzzyParameters.forCommand("open src/Main.java please", "read", CONTEXT))
            .containsEntry("file_path", "src/Main.java");
    }

    @Test
    void theRequestSuppliesTheFileWhenTheTextHasNone() {
        assertThat(FuzzyParameters.forCommand("open it", "read", CONTEXT))
            .containsEntry("file_path", "config/app.yaml");
    }

    @Test
    void aSearchTakesTheQuotedPatternOrElseTheFirstMeaningfulWord() {
        assertThat(FuzzyParameters.forCommand("grep 'needle' now", "grep", CONTEXT)).containsEntry("pattern", "needle");
        assertThat(FuzzyParameters.forCommand("the needle", "search", CONTEXT)).containsEntry("pattern", "needle");
    }

    @Test
    void aShellRequestTakesWhatFollowsTheLeadIn() {
        assertThat(FuzzyParameters.forCommand("please run: make test", "bash", CONTEXT))
            .containsEntry("command", "make test");
    }

    @Test
    void aWriteTakesTheSecondQuotedStringAsItsContent() {
        assertThat(FuzzyParameters.forCommand("write 'out.txt' 'hello'", "write", CONTEXT))
            .containsEntry("content", "hello");
    }
}
