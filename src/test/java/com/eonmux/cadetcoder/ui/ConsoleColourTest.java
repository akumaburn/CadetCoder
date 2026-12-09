package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.UiConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class ConsoleColourTest {

    private UiConfig adoptedSection;
    private ActiveThemes           adoptedThemes;

    @Before
    public void rememberWhatTheConsoleIsDrawnWith() {
        adoptedSection = ConfiguredUi.section();
        adoptedThemes  = ConfiguredUi.themes();
    }

    @After
    public void putItBack() {
        ConfiguredUi.adopt(adoptedSection, adoptedThemes);
    }

    @Test
    public void theAnswerFollowsTheSettingAsItChanges() {
        UiConfig ui = withColour(false);
        assertThat(ConsoleColour.isEnabled()).isFalse();

        ui.setColorEnabled(true);

        assertThat(ConsoleColour.isEnabled()).as("read again, not remembered").isTrue();
    }

    @Test
    public void nothingIsColouredOrPaintedWithColourOff() {
        withColour(false);

        assertThat(ConsoleColour.themeInUse()).isEmpty();
        assertThat(ConsoleColour.colorize("plain", ColorTheme.ColorType.ERROR)).isEqualTo("plain");
        assertThat(ConsoleColour.paint("plain", ColorTheme.ColorType.HEADER)).isEqualTo("plain");
    }

    @Test
    public void anEmptyBlockIsNeverPainted() {
        assertThat(ConsoleColour.paint("", ColorTheme.ColorType.HEADER)).isEmpty();
        assertThat(ConsoleColour.paint(null, ColorTheme.ColorType.HEADER)).isNull();
    }

    /** Draws the console with settings whose colour is as given, and returns those settings. */
    private static UiConfig withColour(boolean enabled) {
        UiConfig ui = new UiConfig();
        ui.setColorEnabled(enabled);
        ConfiguredUi.adopt(ui, new ActiveThemes(ui));
        return ui;
    }
}
