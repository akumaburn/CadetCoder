package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class ScriptLineTest {

    @Test
    public void blankAndCommentLinesAreNotCommands() {
        assertThat(ScriptLine.parse("")).isEmpty();
        assertThat(ScriptLine.parse("   ")).isEmpty();
        assertThat(ScriptLine.parse("  # a note")).isEmpty();
    }

    @Test
    public void aLineIsItsCommandNameAndArguments() {
        ScriptLine line = ScriptLine.parse("  read \"a file.txt\" --lines 3  ").orElseThrow();

        assertThat(line.text()).isEqualTo("read \"a file.txt\" --lines 3");
        assertThat(line.commandName()).isEqualTo("read");
        assertThat(line.arguments()).containsExactly("a file.txt", "--lines", "3");
        assertThat(line.argumentArray()).containsExactly("a file.txt", "--lines", "3");
    }

    @Test
    public void aLeadingSlashIsDroppedButALoneSlashIsKept() {
        assertThat(ScriptLine.parse("/ls src").orElseThrow().commandName()).isEqualTo("ls");
        assertThat(ScriptLine.parse("/").orElseThrow().commandName()).isEqualTo("/");
    }

    @Test
    public void theArgumentsCannotBeChangedFromOutside() {
        List<String> given = new ArrayList<>(List.of("a"));
        ScriptLine   line  = new ScriptLine("x a", "x", given);
        given.add("b");

        assertThat(line.arguments()).containsExactly("a");
        line.argumentArray()[0] = "changed";
        assertThat(line.arguments()).containsExactly("a");
    }
}
