package com.eonmux.cadetcoder.ui;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class ThemePanelsByTypeTest {

    private static final String RESET = "\u001B[0m";

    private static final ColorTheme THEME = ColorTheme.named("t", "test")
            .headers("<h>", "<s>")
            .notices("<ok>", "<w>", "<e>", "<i>")
            .code("<c>", "<str>", "<p>")
            .accents("<a1>", "<a2>", "<dim>")
            .surfaces("[S]", "[SS]")
            .tints("[OK]", "[W]", "[E]")
            .build();

    @Test
    public void headersSpanTheWholeTerminalOnTheirSurface() {
        assertThat(ThemePanels.paintAs("ab", ColorTheme.ColorType.HEADER, THEME, 6))
                .isEqualTo("[SS]ab    " + RESET);
        assertThat(ThemePanels.paintAs("ab", ColorTheme.ColorType.SUBHEADER, THEME, 6))
                .isEqualTo("[S]ab    " + RESET);
    }

    @Test
    public void noticesAreChipsOnTheirOwnTint() {
        assertThat(ThemePanels.paintAs("ab", ColorTheme.ColorType.SUCCESS, THEME, 80))
                .isEqualTo("[OK]ab  " + RESET);
        assertThat(ThemePanels.paintAs("ab", ColorTheme.ColorType.WARNING, THEME, 80))
                .isEqualTo("[W]ab  " + RESET);
        assertThat(ThemePanels.paintAs("ab", ColorTheme.ColorType.ERROR, THEME, 80))
                .isEqualTo("[E]ab  " + RESET);
    }

    @Test
    public void everyOtherTypeIsLeftUnpainted() {
        assertThat(ThemePanels.paintAs("ab", ColorTheme.ColorType.INFO, THEME, 80)).isEqualTo("ab");
    }
}
