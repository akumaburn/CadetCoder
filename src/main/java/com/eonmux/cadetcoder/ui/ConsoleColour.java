package com.eonmux.cadetcoder.ui;

import java.util.Optional;

/**
 * Whether, and with which theme, the plain console is coloured.
 *
 * <p>Colour is withheld in two cases: the user turned it off, or the interactive shell owns the
 * terminal -- the shell strips escapes, classifies each line by its marker and paints it itself
 * through {@link OutputLineStyler}. Every colour decision the console formatter takes goes through
 * here, so the two cases are tested in one place.</p>
 *
 * <p>Thread-safe: it reads the console's settings, which are published safely, and keeps nothing
 * of its own.</p>
 */
final class ConsoleColour {

    private ConsoleColour() {
    }

    /**
     * Whether output may carry colour.
     *
     * @return whether the interface settings allow colour
     */
    static boolean isEnabled() {
        return ConfiguredUi.section().isColorEnabled();
    }

    /**
     * The theme console text is coloured with right now.
     *
     * @return the current theme, or empty when colour is off, the shell owns the terminal, or no
     *         theme is in force
     */
    static Optional<ColorTheme> themeInUse() {
        if (!isEnabled() || TuiMode.isActive()) {
            return Optional.empty();
        }
        return Optional.ofNullable(ConfiguredUi.themes().consoleTheme());
    }

    /**
     * Colours text for its role.
     *
     * @param text the text
     * @param type the colour role
     * @return the coloured text, or {@code text} unchanged when no colour applies
     */
    static String colorize(String text, ColorTheme.ColorType type) {
        return themeInUse().map(theme -> theme.colorize(text, type)).orElse(text);
    }

    /**
     * Paints a coloured block with its role's background; see {@link ThemePanels#paintAs}.
     *
     * @param rendered the colourised block
     * @param type     the colour role it was rendered as
     * @return the block, with its background applied when the theme declares one
     */
    static String paint(String rendered, ColorTheme.ColorType type) {
        if (rendered == null || rendered.isEmpty()) {
            return rendered;
        }
        return themeInUse()
                .map(theme -> ThemePanels.paintAs(rendered, type, theme, TerminalWidth.columns()))
                .orElse(rendered);
    }
}
