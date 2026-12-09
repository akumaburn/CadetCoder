package com.eonmux.cadetcoder.ui;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class PlainLineWrapTest {

    @Test
    public void aHardWrapCutsEveryWidthColumns() {
        assertThat(PlainLineWrap.hardWrap("abcdefg", 3)).containsExactly("abc", "def", "g");
        assertThat(PlainLineWrap.hardWrap("", 3)).containsExactly("");
        assertThat(PlainLineWrap.hardWrap("abc", 0)).isEmpty();
    }

    @Test
    public void aMarkedLineHangsItsContinuationsUnderTheMarker() {
        assertThat(PlainLineWrap.wrapMarked("[WARN] one two three four", 14)).containsExactly(
                "[WARN] one",
                "       two",
                "       three",
                "       four");
    }

    @Test
    public void aFirstWordWiderThanAnyMarkerIsWrappedAsPlainText() {
        assertThat(PlainLineWrap.wrapMarked("Sentence starts here", 10))
                .containsExactly("Sentence", "starts", "here");
    }

    @Test
    public void aWordLongerThanTheLineIsCutWhereTheLineEnds() {
        assertThat(PlainLineWrap.wrapMarked("abcdefghij", 4)).containsExactly("abcd", "efgh", "ij");
    }

    @Test
    public void theIndentIsReadWithTabsAsFourSpaces() {
        assertThat(PlainLineWrap.leadingIndent("\t  x")).isEqualTo("      ");
        assertThat(PlainLineWrap.leadingIndent("x")).isEmpty();
        assertThat(PlainLineWrap.leadingIndent(null)).isEmpty();
        assertThat(PlainLineWrap.expandTabs("a\tb")).isEqualTo("a    b");
    }
}
