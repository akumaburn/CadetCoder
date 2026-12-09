package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.UiConfig;

import java.util.Objects;

/**
 * The themes in force in this run: the interactive shell's, from {@link TuiThemes}, and the plain
 * console's, from {@link ColorThemes}.
 *
 * <p>The two are held apart because each catalogue knows names the other may not, and a name one
 * of them does not know leaves that one as it was. Both start from the configured theme; the
 * {@code theme} command changes them for the rest of the run.</p>
 *
 * <p>Thread-safe: every printing thread reads the themes while a command may choose others, so each
 * is published through a volatile field.</p>
 */
public final class ActiveThemes {

    /** The interface settings, whose {@code colorTheme} names the configured theme. */
    private final UiConfig ui;

    private volatile TuiTheme   shell;
    private volatile ColorTheme console;

    /**
     * Puts the configured theme in force, or the default where the configured one is not known.
     *
     * @param ui the interface settings, read again whenever the configured theme is applied
     */
    public ActiveThemes(UiConfig ui) {
        this.ui      = Objects.requireNonNull(ui, "ui");
        this.shell   = TuiThemes.getTheme(TuiThemes.DEFAULT_THEME);
        this.console = ColorThemes.getTheme(TuiThemes.DEFAULT_THEME);
        applyConfiguredShellTheme();
        followConfiguration();
    }

    /** @return the theme the interactive shell is drawn in */
    public TuiTheme shellTheme() {
        return shell;
    }

    /** @return the theme console text is coloured with */
    public ColorTheme consoleTheme() {
        return console;
    }

    /**
     * Draws the interactive shell in a theme from now on.
     *
     * @param themeName the theme's name
     * @return whether there is such a theme; when there is not, nothing changed
     */
    public boolean useShellTheme(String themeName) {
        TuiTheme theme = TuiThemes.getTheme(themeName);
        if (theme == null) {
            return false;
        }
        shell = theme;
        return true;
    }

    /**
     * Colours console text with a theme from now on.
     *
     * @param themeName the theme's name
     * @return whether there is such a theme; when there is not, nothing changed
     */
    public boolean useConsoleTheme(String themeName) {
        ColorTheme theme = ColorThemes.getTheme(themeName);
        if (theme == null) {
            return false;
        }
        console = theme;
        return true;
    }

    /**
     * Draws the interactive shell in the configured theme, falling back to
     * {@link TuiThemes#DEFAULT_THEME}.
     *
     * @return whether the configured theme was applied; {@code false} when the default stands
     */
    public boolean applyConfiguredShellTheme() {
        return applyShellTheme(ui.getColorTheme());
    }

    /**
     * Draws the interactive shell in a theme, falling back to {@link TuiThemes#DEFAULT_THEME}.
     *
     * @param themeName the theme asked for, which may be {@code null}, empty or unknown
     * @return whether that theme was applied; {@code false} when the default was used instead
     */
    public boolean applyShellTheme(String themeName) {
        if (themeName != null && !themeName.isEmpty() && useShellTheme(themeName)) {
            return true;
        }
        useShellTheme(TuiThemes.DEFAULT_THEME);
        return false;
    }

    /**
     * Puts the configured theme in force in both places that know it.
     *
     * <p>A name either catalogue does not know leaves that one as it was, and an empty name leaves
     * both.</p>
     */
    public void followConfiguration() {
        String themeName = ui.getColorTheme();
        if (themeName == null || themeName.isEmpty()) {
            return;
        }
        useShellTheme(themeName);
        useConsoleTheme(themeName);
    }
}
