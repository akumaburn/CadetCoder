package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EditActionArgumentsTest {

    private static final String BLOCK = "EDIT_START\nOLD: a\nNEW: b\nREPLACE_ALL: true\nEDIT_END";

    @Test
    void aStructuredEditIsWrittenAsAnEditBlock() {
        ParsedAction action = new ParsedAction.Builder("edit")
            .setParameters(Map.of("file_path", "x.java", "old_string", "a", "new_string", "b", "replace_all", "true"))
            .build();

        assertThat(EditActionArguments.edit(action)).isEqualTo(new ActionArgv("multiedit", List.of("x.java", BLOCK)));
    }

    @Test
    void anEditRequestInWordsStaysAnEdit() {
        ParsedAction action = new ParsedAction.Builder("edit").addParameter("file_path", "x.java").build();

        ActionArgv argv = EditActionArguments.edit(action);

        assertThat(argv.command()).isEqualTo("edit");
        assertThat(argv.args()).startsWith("x.java");
    }

    @Test
    void aListOfEditsBecomesOneBlockPerEditSkippingThoseWithoutOldText() {
        ParsedAction action = new ParsedAction.Builder("multiedit")
            .addParameter("file_path", "x.java")
            .addParameter("edits", List.of(Map.of("old", "a", "new", "b", "all", "true"), Map.of("new", "c")))
            .build();

        assertThat(EditActionArguments.multiedit(action)).isEqualTo(new ActionArgv("multiedit", List.of("x.java", BLOCK)));
    }

    @Test
    void editsWrittenAsTextAreKeptAsTheyAre() {
        ParsedAction action = new ParsedAction.Builder("multiedit")
            .addParameter("file_path", "x.java")
            .addParameter("edits", BLOCK)
            .build();

        assertThat(EditActionArguments.multiedit(action).args()).containsExactly("x.java", BLOCK);
    }

    @Test
    void aMultieditWithoutEditsHasOnlyItsPath() {
        ParsedAction action = new ParsedAction.Builder("multiedit").addParameter("file_path", "x.java").build();

        assertThat(EditActionArguments.multiedit(action).args()).containsExactly("x.java");
    }
}
