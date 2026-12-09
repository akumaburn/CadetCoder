package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Whether a {@code theme} invocation named a theme. */
public class ThemeOptionsTest {

    @Test
    public void aNameNamesATheme() {
        assertThat(new ThemeOptions("nord", false, false).namesATheme()).isTrue();
    }

    @Test
    public void anEmptyNameNamesNothing() {
        assertThat(new ThemeOptions("", false, false).namesATheme()).isFalse();
    }

    @Test
    public void noNameNamesNothing() {
        assertThat(new ThemeOptions(null, true, true).namesATheme()).isFalse();
    }
}
