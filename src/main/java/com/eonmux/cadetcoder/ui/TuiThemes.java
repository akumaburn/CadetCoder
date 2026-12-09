package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.UiConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The themes the interactive shell can be drawn in: the built-in ones of {@link BuiltInTuiThemes}.
 *
 * <p>Which one is in force belongs to the run, and is held by {@link ActiveThemes}.</p>
 *
 * <p>Immutable once the class is loaded, and thread-safe.</p>
 */
public final class TuiThemes {
    private static final Map<String, TuiTheme> themes = builtIn();
    /** The theme in force when nothing has been chosen, or when what was chosen is not a theme. */
    public static final String DEFAULT_THEME = UiConfig.DEFAULT_COLOR_THEME;

    private TuiThemes() {
    }

    /** Every built-in theme, by name. */
    private static Map<String, TuiTheme> builtIn() {
        Map<String, TuiTheme> named = new HashMap<>();
        BuiltInTuiThemes.all().forEach(theme -> named.put(theme.getName(), theme));
        return Collections.unmodifiableMap(named);
    }

    /**
     * Get all available theme names
     *
     * @return the names, as an unmodifiable view
     */
    public static Set<String> getAvailableThemes() {
        return themes.keySet();
    }

    /**
     * Get theme by name
     */
    public static TuiTheme getTheme(String themeName) {
        return themes.get(themeName);
    }

    /**
     * Get theme descriptions
     */
    public static Map<String, String> getThemeDescriptions() {
        Map<String, String> descriptions = new HashMap<>();
        for (Map.Entry<String, TuiTheme> entry : themes.entrySet()) {
            descriptions.put(entry.getKey(), entry.getValue().getDescription());
        }
        return descriptions;
    }

    /**
     * Validate that all themes are properly configured for TUI usage.
     *
     * @return List of validation issues, empty if all themes are valid
     */
    public static List<String> validateThemes() {
        List<String> issues = new ArrayList<>();
        for (Map.Entry<String, TuiTheme> entry : themes.entrySet()) {
            issues.addAll(issuesOf(entry.getKey(), entry.getValue()));
        }
        return issues;
    }

    /** What is wrong with one theme, each as a sentence naming it. */
    private static List<String> issuesOf(String themeName, TuiTheme theme) {
        String which = "Theme '" + themeName + "' ";
        if (theme == null) {
            return List.of(which + "is null");
        }
        List<String> issues = new ArrayList<>();
        if (isBlank(theme.getName())) {
            issues.add(which + "has invalid name");
        }
        if (isBlank(theme.getDescription())) {
            issues.add(which + "has invalid description");
        }
        if (theme.getWindowBackground() == null) {
            issues.add(which + "missing window background color");
        }
        if (theme.getTextNormal() == null) {
            issues.add(which + "missing normal text color");
        }
        if (theme.getFieldActive() == null) {
            issues.add(which + "missing active field color");
        }
        issues.addAll(paintIssuesOf(which, theme));
        return issues;
    }

    /**
     * What is missing from a theme's message colours and backgrounds.
     *
     * <p>Areas of the console are separated by painted backgrounds; a theme without them renders
     * every banner and notice as bare text, so their absence is a defect like a missing message
     * colour, not an optional extra.</p>
     */
    private static List<String> paintIssuesOf(String which, TuiTheme theme) {
        List<String> issues = new ArrayList<>();
        if (anyNull(theme.getSuccess(), theme.getWarning(), theme.getError(), theme.getInfo())) {
            issues.add(which + "missing essential message colors");
        }
        if (anyNull(theme.getSurface(), theme.getSurfaceStrong(),
                    theme.getSuccessBg(), theme.getWarningBg(), theme.getErrorBg())) {
            issues.add(which + "missing surface or tint backgrounds");
        }
        return issues;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isEmpty();
    }

    private static boolean anyNull(Object... values) {
        for (Object value : values) {
            if (value == null) {
                return true;
            }
        }
        return false;
    }
}
