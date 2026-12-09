package com.eonmux.cadetcoder.ui;

import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class ConsoleTableTest {

    private static final String RULE = Glyphs.system().isUnicode() ? "─" : "=";

    private static final List<String[]> ROWS = List.of(
            new String[] {"Name", "Size"},
            new String[] {"a.txt", "12"},
            new String[] {"longer.txt", "3"});

    @Test
    public void everyColumnButTheLastIsPaddedToItsWidestCellAndTwoSpaces() {
        assertThat(new ConsoleTable(ROWS).lines()).containsExactly(
                "Name        Size",
                "a.txt       12",
                "longer.txt  3");
    }

    @Test
    public void aHeaderIsFollowedByARuleAsWideAsTheTable() {
        assertThat(new ConsoleTable(ROWS).linesWithHeader(null)).containsExactly(
                "Name        Size",
                RULE.repeat(12) + RULE.repeat(4),
                "a.txt       12",
                "longer.txt  3");
    }

    @Test
    public void aThemedHeaderIsColouredCellByCellAndItsRuleDimmed() {
        ColorTheme theme = ColorTheme.named("t", "test")
                .headers("<h>", "<s>")
                .notices("<ok>", "<w>", "<e>", "<i>")
                .code("<c>", "<str>", "<p>")
                .accents("<a1>", "<a2>", "<dim>")
                .build();

        List<String> lines = new ConsoleTable(ROWS).linesWithHeader(theme);

        String reset = theme.getReset();
        String bold  = theme.getBold();
        assertThat(lines.get(0)).isEqualTo(bold + "<h>Name        " + reset + bold + "<h>Size" + reset);
        assertThat(lines.get(1)).isEqualTo("<dim>" + RULE.repeat(16) + reset);
    }

    @Test
    public void noRowsMakeNoLines() {
        assertThat(new ConsoleTable(List.of()).lines()).isEmpty();
        assertThat(new ConsoleTable(List.of()).linesWithHeader(null)).isEmpty();
    }
}
