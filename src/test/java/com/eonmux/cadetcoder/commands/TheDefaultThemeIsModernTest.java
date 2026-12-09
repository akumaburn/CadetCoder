package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.TuiThemes;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A new configuration and {@code theme reset} both give the {@code modern} theme.
 *
 * <p>The default is one constant, {@link UiConfig#DEFAULT_COLOR_THEME}. A second
 * copy of it in the configuration or in {@code theme reset} can name another theme than the one
 * the shell falls back to.</p>
 */
public class TheDefaultThemeIsModernTest {

    private TestOutputCapture output;
    private TestServices      services;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
        services = TestServices.create();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void aNewConfigurationUsesTheModernTheme() {
        assertThat(new Configuration().getUi().getColorTheme()).isEqualTo("modern");
        assertThat(TuiThemes.DEFAULT_THEME).isEqualTo("modern");
    }

    @Test
    public void resetGoesBackToTheModernTheme() {
        ThemeCommand theme = services.command(ThemeCommand.class);
        theme.execute(new String[] {"set", "dracula"});

        assertThat(theme.execute(new String[] {"reset"})).isZero();

        assertThat(services.services().themes().shellTheme().getName()).isEqualTo("modern");
        assertThat(services.settings().getUi().getColorTheme())
                .isEqualTo("modern");
    }
}
