package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Style;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class StyledLineBreakerTest {

    private static List<String> texts(List<Line> lines) {
        return lines.stream().map(line -> line.rawContent().stripTrailing()).toList();
    }

    @Test
    public void wordsBreakAtSpacesAndContinuationsHangUnderTheIndent() {
        List<Line> lines = new StyledLineBreaker(10, "  ", Style.EMPTY)
                .breakLines(List.of(new StyledRun("hello world again", Style.EMPTY, null)),
                            List.of(Span.raw("- ")));

        assertThat(texts(lines)).containsExactly("- hello", "  world", "  again");
    }

    @Test
    public void aWordWiderThanTheLineIsSplitAcrossLines() {
        List<Line> lines = new StyledLineBreaker(4, "", Style.EMPTY)
                .breakLines(List.of(new StyledRun("abcdefghij", Style.EMPTY, null)), List.of());

        assertThat(texts(lines)).containsExactly("abcd", "efgh", "ij");
    }

    @Test
    public void aLineTheBreakMadeNeverOpensWithTheSpace() {
        List<Line> lines = new StyledLineBreaker(5, "", Style.EMPTY)
                .breakLines(List.of(new StyledRun("abcde  fg", Style.EMPTY, null)), List.of());

        assertThat(lines).hasSize(2);
        assertThat(lines.get(1).rawContent()).isEqualTo("fg");
    }

    @Test
    public void eachRunKeepsItsStyleAndLink() {
        Style      bold  = Style.EMPTY.bold();
        List<Line> lines = new StyledLineBreaker(40, "", Style.EMPTY)
                .breakLines(List.of(new StyledRun("see", Style.EMPTY, null),
                                    new StyledRun("docs", bold, "https://x.y")), List.of());

        Span docs = lines.get(0).spans().get(1);
        assertThat(docs.content()).isEqualTo("docs");
        assertThat(docs.style().addModifiers()).isEqualTo(bold.addModifiers());
    }

    @Test
    public void noRunsStillMakeOneLine() {
        assertThat(new StyledLineBreaker(10, "", Style.EMPTY).breakLines(List.of(), List.of())).hasSize(1);
    }
}
