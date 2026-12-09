package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Color;
import dev.tamboui.style.Style;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TuiThemeBuilderTest {

    private static final Style A = Style.EMPTY.fg(Color.RED);
    private static final Style B = Style.EMPTY.fg(Color.GREEN);

    private static TuiTheme.Builder everyStyleGroup() {
        return TuiTheme.named("t", "a test theme")
                       .window(A, B, A)
                       .text(A, B, A, B)
                       .fields(A, B, A)
                       .notices(A, B, A, B)
                       .code(A, B, A)
                       .accents(A, B, A, B)
                       .menu(A, B, A, B);
    }

    @Test
    public void aThemeMissingAStyleGroupIsRefusedWhenBuilt() {
        assertThatThrownBy(() -> everyStyleGroup().build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'t'")
                .hasMessageContaining("LABEL")
                .hasMessageContaining("STATUS");
    }

    @Test
    public void eachStyleIsKeptInTheSlotItWasGivenFor() {
        TuiTheme theme = everyStyleGroup().labels(A, B).build();

        assertThat(theme.getName()).isEqualTo("t");
        assertThat(theme.getDescription()).isEqualTo("a test theme");
        assertThat(theme.getWindowBackground()).isEqualTo(A);
        assertThat(theme.getWindowBorder()).isEqualTo(B);
        assertThat(theme.getTextActive()).isEqualTo(B);
        assertThat(theme.getLabel()).isEqualTo(A);
        assertThat(theme.getStatus()).isEqualTo(B);
    }

    @Test
    public void surfacesAndTintsAreOptional() {
        TuiTheme plain  = everyStyleGroup().labels(A, B).build();
        TuiTheme tinted = everyStyleGroup().labels(A, B)
                                           .surfaces(Color.BLACK, Color.WHITE)
                                           .tints(Color.GREEN, Color.YELLOW, Color.RED)
                                           .build();

        assertThat(plain.getSurface()).isNull();
        assertThat(plain.getErrorBg()).isNull();
        assertThat(tinted.getSurfaceStrong()).isEqualTo(Color.WHITE);
        assertThat(tinted.getWarningBg()).isEqualTo(Color.YELLOW);
    }

    @Test
    public void theBuiltInThemesComeInTheirListedOrderAndPassValidation() {
        List<TuiTheme> themes = BuiltInTuiThemes.all();

        assertThat(themes).extracting(TuiTheme::getName).containsExactly(
                "modern", "matrix", "default", "solarized-dark", "solarized-light", "monokai",
                "nord", "dracula", "gruvbox-dark", "one-dark");
        assertThat(TuiThemes.validateThemes()).isEmpty();
    }
}
