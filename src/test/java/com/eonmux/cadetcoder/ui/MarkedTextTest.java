package com.eonmux.cadetcoder.ui;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class MarkedTextTest {

    private static final String INFO = Glyphs.system().infoMarker();

    @Test
    public void continuationLinesAreSetUnderTheFirstLinesText() {
        assertThat(MarkedText.compose("*", "first\nsecond\n\n", "")).isEqualTo("* first\n  second");
    }

    @Test
    public void aBlankMessageIsLaidOutAsNothing() {
        assertThat(MarkedText.compose("*", "", "")).isEmpty();
        assertThat(MarkedText.compose("*", null, "")).isEmpty();
    }

    @Test
    public void theCloserEndsTheFirstLineRatherThanTheBlock() {
        assertThat(MarkedText.compose("===", "Title\nmore", " ===")).isEqualTo("=== Title ===\n    more");
    }

    @Test
    public void aFencedMessageIsMarkedOnEveryLine() {
        assertThat(MarkedText.compose(">", "```\ncode\n```", "")).isEqualTo("> ```\n> code\n> ```");
    }

    @Test
    public void anUnmarkedMessageHasNoIndent() {
        assertThat(MarkedText.compose("", "one\ntwo", "")).isEqualTo("one\ntwo");
    }

    @Test
    public void aFenceIsFoundOnAnyLineEvenIndented() {
        assertThat(MarkedText.carriesFence("text\n   ~~~")).isTrue();
        assertThat(MarkedText.carriesFence("no fence ``` here")).isFalse();
        assertThat(MarkedText.carriesFence("")).isFalse();
        assertThat(MarkedText.carriesFence(null)).isFalse();
    }

    @Test
    public void programOutputIsIndentedWithItsEmptyLinesLeftEmpty() {
        assertThat(MarkedText.nestedAsProgramOutput("x\n\ny\n")).isEqualTo("  x\n\n  y");
        assertThat(MarkedText.nestedAsProgramOutput("```\nx")).isEqualTo("  ```\n  x");
    }

    @Test
    public void aFencedStepOutputIsMarkedSoItsFencesAreInert() {
        assertThat(MarkedText.nestedUnderStep("x\ny")).isEqualTo("  x\n  y");
        assertThat(MarkedText.nestedUnderStep("```\nx")).isEqualTo(INFO + " ```\n" + INFO + " x");
    }

    @Test
    public void proseWithAFenceIsLeftAsItStands() {
        String fenced = "```\n" + "word ".repeat(60) + "\n```";
        assertThat(MarkedText.readableProse(fenced)).isEqualTo(fenced);
        assertThat(MarkedText.readableProse("short line")).isEqualTo("short line");
    }
}
