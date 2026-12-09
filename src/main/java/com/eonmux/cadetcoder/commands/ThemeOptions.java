package com.eonmux.cadetcoder.commands;

/**
 * What one {@code theme} invocation asked for beyond its action.
 *
 * @param themeName the theme named on the command line; empty or {@code null} when none was
 * @param save      whether the choice is to be written to the configuration file ({@code --save})
 * @param verbose   whether to show detail ({@code --verbose})
 */
record ThemeOptions(String themeName, boolean save, boolean verbose) {

    /** @return whether a theme was named at all */
    boolean namesATheme() {
        return themeName != null && !themeName.isEmpty();
    }
}
