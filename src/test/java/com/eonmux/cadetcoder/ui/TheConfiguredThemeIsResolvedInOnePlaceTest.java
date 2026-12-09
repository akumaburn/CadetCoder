package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.UiConfig;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a configured theme name means, and where that is decided.
 *
 * <h2>The defect</h2>
 *
 * <p>It was decided twice. The theme manager read the setting through four {@code getMethod} lookups
 * against {@code ConfigStore} by string name, inside a catch-all that discarded whatever came
 * back -- so renaming any of the four would have gone on compiling while silently ceasing to honour
 * the user's theme. The interactive shell then resolved the same setting again on startup, in its
 * own words, with its own idea of what an unknown name means. Which answer applied depended on
 * whether the process had opened a shell, so a misspelled theme name behaved differently for
 * {@code cadet ls} than for {@code cadet -i}.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>That a name that is a theme is applied; that one that is not falls back to the default rather
 * than leaving whatever happened to be in force; that the same is true of an absent or empty name,
 * which is what a fresh configuration has; that the caller is told which of the two happened; and
 * that there is a theme in force at all times, since every render asks for one.</p>
 */
public class TheConfiguredThemeIsResolvedInOnePlaceTest {

    private static final String A_REAL_THEME = "nord";

    private final UiConfig ui     = new UiConfig();
    private final ActiveThemes           themes = new ActiveThemes(ui);

    @Test
    public void anameThatIsAThemeIsApplied() {
        assertThat(themes.applyShellTheme(A_REAL_THEME)).isTrue();
        assertThat(themes.shellTheme().getName()).isEqualTo(A_REAL_THEME);
    }

    @Test
    public void anameThatIsNotAThemeFallsBackToTheDefault() {
        themes.useShellTheme(A_REAL_THEME);

        assertThat(themes.applyShellTheme("no-such-theme")).isFalse();
        assertThat(themes.shellTheme().getName())
                .isEqualTo(TuiThemes.DEFAULT_THEME);
    }

    @Test
    public void anabsentNameFallsBackToTheDefault() {
        // What a configuration that has never had a theme set looks like.
        themes.useShellTheme(A_REAL_THEME);

        assertThat(themes.applyShellTheme(null)).isFalse();
        assertThat(themes.shellTheme().getName())
                .isEqualTo(TuiThemes.DEFAULT_THEME);
    }

    @Test
    public void anemptyNameFallsBackToTheDefault() {
        themes.useShellTheme(A_REAL_THEME);

        assertThat(themes.applyShellTheme("")).isFalse();
        assertThat(themes.shellTheme().getName())
                .isEqualTo(TuiThemes.DEFAULT_THEME);
    }

    @Test
    public void theDefaultIsItselfATheme() {
        assertThat(TuiThemes.getAvailableThemes())
                .contains(TuiThemes.DEFAULT_THEME);
    }

    @Test
    public void readingTheConfigurationLeavesAThemeInForce() {
        // It also runs while the themes are being built, so it must answer rather than raise
        // whatever the configuration turns out to be.
        themes.applyConfiguredShellTheme();

        assertThat(themes.shellTheme()).isNotNull();
        assertThat(themes.shellTheme().getName()).isNotEmpty();
    }

    @Test
    public void thereIsAThemeInForceBeforeAnybodyChoosesOne() {
        assertThat(themes.shellTheme()).isNotNull();
    }
}
