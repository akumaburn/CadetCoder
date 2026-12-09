package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * One replacement {@code multiedit} makes.
 */
public class EditOperationTest {

    @Test
    public void replacesOnlyTheFirstOccurrenceByDefault() {
        EditOperation operation = new EditOperation("a", "b", false);

        assertThat(operation.applyTo("a a a")).isEqualTo("b a a");
    }

    @Test
    public void replacesEveryOccurrenceWhenAskedTo() {
        EditOperation operation = new EditOperation("a", "b", true);

        assertThat(operation.applyTo("a a a")).isEqualTo("b b b");
    }

    @Test
    public void refusesAnEmptyOldText() {
        EditOperation operation = new EditOperation("", "b", false);

        assertThatThrownBy(() -> operation.applyTo("text"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Old text to find cannot be empty");
    }

    @Test
    public void refusesAReplacementThatChangesNothing() {
        EditOperation operation = new EditOperation("same", "same", true);

        assertThatThrownBy(() -> operation.applyTo("same"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Old and new strings cannot be the same");
    }

    @Test
    public void aMissSaysWhatTheTextHoldsInstead() {
        EditOperation operation = new EditOperation("    int value = 30;", "int value = 45;", false);

        assertThatThrownBy(() -> operation.applyTo("class Thing {\n  int value = 30;\n}\n"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("spacing at the start or end")
                .hasMessageContaining("  int value = 30;");
    }
}
