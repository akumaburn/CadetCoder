package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Each {@code theme} action answers to its alias, in any case, as its usage text promises. */
public class ThemeActionNamesTest {

    private TestServices      services;
    private TestOutputCapture output;

    @Before
    public void setUp() {
        services = TestServices.create();
        services.settings().getUi().setColorEnabled(false);

        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    private ThemeCommand theme() {
        return new ThemeCommand(services.services().config(), services.services().themes());
    }

    @Test
    public void lsListsTheThemes() {
        assertThat(theme().execute(new String[] {"LS"})).isZero();
        assertThat(output.getStdout()).contains("Available TUI Themes");
    }

    @Test
    public void applySetsATheme() {
        assertThat(theme().execute(new String[] {"apply", "nord"})).isZero();
        assertThat(services.services().themes().shellTheme().getName()).isEqualTo("nord");
    }

    @Test
    public void infoShowsTheCurrentTheme() {
        assertThat(theme().execute(new String[] {"info"})).isZero();
        assertThat(output.getStdout()).contains("Current TUI Theme");
    }

    @Test
    public void checkValidatesTheThemes() {
        assertThat(theme().execute(new String[] {"check"})).isZero();
        assertThat(output.getStdout()).contains("TUI Theme Validation");
    }

    @Test
    public void anEmptyActionLists() {
        assertThat(theme().execute(new String[] {""})).isZero();
        assertThat(output.getStdout()).contains("Available TUI Themes");
    }
}
