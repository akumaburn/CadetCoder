package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A help section is fixed once built, whatever happens to the lists it was built from. */
public class HelpContentSectionTest {

    @Test
    public void aSectionKeepsTheRowsItWasBuiltWith() {
        List<HelpContent.Entry> entries = new ArrayList<>();
        entries.add(new HelpContent.Entry("/read", "Read a file"));
        List<String> notes = new ArrayList<>(List.of("A note"));

        HelpContent.Section section = new HelpContent.Section("Files", entries, notes);
        entries.add(new HelpContent.Entry("/write", "Write a file"));
        notes.clear();

        assertThat(section.entries()).extracting(HelpContent.Entry::term).containsExactly("/read");
        assertThat(section.notes()).containsExactly("A note");
    }

    @Test
    public void aSectionCannotBeChangedThroughWhatItReturns() {
        HelpContent.Section section = new HelpContent.Section(
                "Files", List.of(new HelpContent.Entry("/read", "Read a file")), List.of());

        assertThatThrownBy(() -> section.entries().add(new HelpContent.Entry("/x", "y")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    public void theDescriptionColumnStartsAfterTheWidestTerm() {
        HelpContent.Section section = new HelpContent.Section("Keys", List.of(
                new HelpContent.Entry("F1", "Help"),
                new HelpContent.Entry("Ctrl+Q", "Quit")), List.of());

        assertThat(section.width()).isEqualTo("Ctrl+Q".length());
        assertThat(HelpContent.row(section.entries().get(0), section.width()))
                .isEqualTo("  F1      Help");
    }
}
