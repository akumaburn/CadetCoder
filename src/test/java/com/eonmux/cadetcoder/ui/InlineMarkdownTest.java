package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Style;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class InlineMarkdownTest {

    private final MarkdownStyles styles = new MarkdownStyles(null);
    private final InlineMarkdown inline = new InlineMarkdown(styles);

    @Test
    public void codeLinksAndEmphasisBecomeTheirOwnRuns() {
        List<StyledRun> runs = inline.parse("run `ls` then **look** at [docs](https://x.y) _now_");

        assertThat(runs).extracting(StyledRun::text)
                        .containsExactly("run ", "ls", " then ", "look", " at ", "docs", " ", "now");
        assertThat(runs.get(1).style()).isEqualTo(styles.inlineCode());
        assertThat(runs.get(3).style()).isEqualTo(styles.normal().bold());
        assertThat(runs.get(5).href()).isEqualTo("https://x.y");
        assertThat(runs.get(7).style()).isEqualTo(styles.normal().italic());
    }

    @Test
    public void markersInsideIdentifiersStayLiteral() {
        assertThat(inline.parse("my_file_name and a*b")).extracting(StyledRun::text)
                                                         .containsExactly("my_file_name and a*b");
    }

    @Test
    public void anEscapedMarkerIsPlainText() {
        assertThat(inline.parse("\\*not\\* \\q")).extracting(StyledRun::text)
                                                .containsExactly("*not* \\q");
    }

    @Test
    public void anUnclosedConstructIsKeptAsWritten() {
        assertThat(inline.parse("a `b [c](d")).extracting(StyledRun::text).containsExactly("a `b [c](d");
    }

    @Test
    public void aLinkWithNoAddressLinksNowhere() {
        assertThat(inline.parse("[text]( )").get(0).href()).isNull();
    }

    @Test
    public void anEmptyLineIsOneEmptyRun() {
        assertThat(inline.parse(null)).containsExactly(new StyledRun("", Style.EMPTY, null));
        assertThat(inline.parse("")).hasSize(1);
    }

    @Test
    public void aRestyledRunKeepsItsTextAndLink() {
        StyledRun run = new StyledRun("t", Style.EMPTY, "h").restyled(Style.EMPTY.bold());

        assertThat(run).isEqualTo(new StyledRun("t", Style.EMPTY.bold(), "h"));
    }

    @Test
    public void withoutAThemeEveryElementIsUnstyledButForItsEmphasis() {
        assertThat(styles.normal()).isEqualTo(Style.EMPTY);
        assertThat(styles.heading(1)).isEqualTo(Style.EMPTY.bold());
        assertThat(styles.heading(4)).isEqualTo(styles.heading(3));
        assertThat(styles.link()).isEqualTo(Style.EMPTY.underlined());
        assertThat(styles.bullet()).isEqualTo(Style.EMPTY);
        assertThat(styles.dim()).isEqualTo(Style.EMPTY);
    }

    @Test
    public void aThemesSlotsAreTheStylesDrawnIn() {
        TuiTheme       theme  = TuiThemes.getTheme("default");
        MarkdownStyles themed = new MarkdownStyles(theme);

        assertThat(themed.normal()).isEqualTo(theme.getTextNormal());
        assertThat(themed.heading(1)).isEqualTo(theme.getAccent1().bold());
        assertThat(themed.inlineCode()).isEqualTo(theme.getString());
        assertThat(themed.code()).isNotNull();
    }
}
