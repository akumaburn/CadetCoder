package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ActionTagProseTest {

    private static final ParsingContext CONTEXT = new ParsingContext.Builder("open notes/todo.md").build();

    @Test
    void aCommandNamedInTheTextIsTheCommand() {
        assertThat(ActionTagProse.commandIn("Please grep for it", CONTEXT)).isEqualTo("grep");
    }

    @Test
    void aVerbStandsForItsCommand() {
        assertThat(ActionTagProse.commandIn("Display the file", CONTEXT)).isEqualTo("read");
        assertThat(ActionTagProse.commandIn("modify it", CONTEXT)).isEqualTo("edit");
    }

    @Test
    void withoutACueTheContextSuggestsTheCommand() {
        assertThat(ActionTagProse.commandIn("hmm", CONTEXT)).isEqualTo(CONTEXT.suggestCommand());
    }

    @Test
    void theFileComesFromTheTextBeforeTheRequest() {
        assertThat(ActionTagProse.parametersIn("look at src/A.java", "read", CONTEXT))
            .containsEntry("file_path", "src/A.java");
        assertThat(ActionTagProse.parametersIn("look at it", "read", CONTEXT))
            .containsEntry("file_path", "notes/todo.md");
    }

    @Test
    void aSearchTakesTheFirstQuotedStringAsItsPattern() {
        assertThat(ActionTagProse.parametersIn("search for \"TODO\" in 'src'", "grep", CONTEXT))
            .containsEntry("pattern", "TODO");
    }

    @Test
    void aWriteTakesTheSecondQuotedStringAsItsContent() {
        assertThat(ActionTagProse.parametersIn("write \"out.txt\" with \"hello\"", "write", CONTEXT))
            .containsEntry("content", "hello");
    }
}
