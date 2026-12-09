package com.eonmux.cadetcoder.config;

/**
 * The {@code ui} section of {@code config.json}.
 *
 * <p>Not thread-safe; see {@link Configuration}.</p>
 */
public final class UiConfig {
    /** The theme a new configuration uses, and the one {@code theme reset} goes back to. */
    public static final String DEFAULT_COLOR_THEME = "modern";

    private boolean colorEnabled       = true;
    private String  colorTheme         = DEFAULT_COLOR_THEME;
    private int     verbosityLevel     = VERBOSITY.NORMAL.ordinal();
    private boolean interactivePrompts = true;

    /**
     * Whether the console echoes the full output of commands the AI runs.
     *
     * <p>Off by default: an agentic turn runs many commands and printing every one's raw output
     * buries the reasoning and the result. The record of what ran, in what order, and whether it
     * worked is always shown. This affects the console only -- the output still reaches the model
     * and the logs either way.</p>
     */
    private boolean showCommandOutput = false;

    /**
     * Whether a reasoning model's thinking tokens are printed inline rather than collapsed.
     *
     * <p>Off by default: in the shell the thinking is a collapsed run that opens on click or
     * {@code Tab}, so the toggle is the open itself and this setting is only for printing it
     * inline everywhere -- including a plain console, where there is nothing to click. The
     * thinking itself is shown only when the model produced some, and never changes what the
     * model receives; see ThinkingView.</p>
     */
    private boolean showThinking = false;

    public boolean isShowCommandOutput() {
        return showCommandOutput;
    }

    public void setShowCommandOutput(boolean showCommandOutput) {
        this.showCommandOutput = showCommandOutput;
    }

    public boolean isShowThinking() {
        return showThinking;
    }

    public void setShowThinking(boolean showThinking) {
        this.showThinking = showThinking;
    }

    public boolean isColorEnabled() {
        return colorEnabled;
    }

    public void setColorEnabled(boolean colorEnabled) {
        this.colorEnabled = colorEnabled;
    }

    public String getColorTheme() {
        return colorTheme;
    }

    public void setColorTheme(String colorTheme) {
        this.colorTheme = colorTheme;
    }

    public int getVerbosityLevel() {
        return verbosityLevel;
    }

    /**
     * @param verbosityLevel one of {@link VERBOSITY}'s three levels. A number above the last of
     *                       them does not make the tool louder, it makes it inconsistent: the
     *                       readers that compare ordinals read it as verbose and the ones that
     *                       compare for equality read it as neither.
     */
    public void setVerbosityLevel(int verbosityLevel) {
        this.verbosityLevel = SettingCorrections.within(verbosityLevel, 0, VERBOSITY.values().length - 1);
    }

    public boolean isInteractivePrompts() {
        return interactivePrompts;
    }

    public void setInteractivePrompts(boolean interactivePrompts) {
        this.interactivePrompts = interactivePrompts;
    }

    public enum VERBOSITY {
        MINIMAL,
        NORMAL,
        VERBOSE
    }
}
