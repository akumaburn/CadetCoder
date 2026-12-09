package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code EDIT_START}/{@code EDIT_END} block format {@code multiedit} reads.
 */
public class EditBlocksTest {

    @Test
    public void aCompleteBlockIsPresent() {
        assertThat(EditBlocks.present("EDIT_START\nOLD: a\nNEW: b\nEDIT_END")).isTrue();
    }

    @Test
    public void proseAndNothingAreNotBlocks() {
        assertThat(EditBlocks.present("please rename a to b")).isFalse();
        assertThat(EditBlocks.present(null)).isFalse();
    }

    @Test
    public void readsEachBlockInOrder() {
        List<EditOperation> operations = EditBlocks.parse(
                "EDIT_START\nOLD: a\nNEW: b\nREPLACE_ALL: true\nEDIT_END\n"
                + "EDIT_START\nOLD: c\nNEW: d\nREPLACE_ALL: false\nEDIT_END");

        assertThat(operations).containsExactly(new EditOperation("a", "b", true),
                                               new EditOperation("c", "d", false));
    }

    @Test
    public void aBlockWithoutReplaceAllReplacesOnce() {
        List<EditOperation> operations = EditBlocks.parse("EDIT_START\nOLD: a\nNEW: b\nEDIT_END");

        assertThat(operations).containsExactly(new EditOperation("a", "b", false));
    }

    @Test
    public void keepsTheWhitespaceOfMultiLineTexts() {
        List<EditOperation> operations = EditBlocks.parse(
                "EDIT_START\nOLD:     if (a) {\n        b();\n    }\nNEW:     c();\nEDIT_END");

        assertThat(operations).containsExactly(
                new EditOperation("    if (a) {\n        b();\n    }", "    c();", false));
    }

    @Test
    public void nothingParsesFromNothing() {
        assertThat(EditBlocks.parse(null)).isEmpty();
        assertThat(EditBlocks.parse("no blocks here")).isEmpty();
    }
}
