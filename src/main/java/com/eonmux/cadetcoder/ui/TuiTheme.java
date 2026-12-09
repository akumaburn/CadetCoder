package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Color;
import dev.tamboui.style.Style;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * TamboUI-native color theme for the interactive TUI.
 *
 * <p>Every UI element is described by an immutable {@link Style} (foreground/background
 * colour plus modifiers). The slots are named by role rather than by backend, so the rest
 * of the application (theme command, validation, manager) does not depend on how the
 * terminal draws them.</p>
 *
 * <p>Built with {@link #named}, one call per group of related slots. Immutable, and so safe to
 * share between threads.</p>
 */
public final class TuiTheme {

    /** The elements a theme gives a text style for. */
    private enum Slot {
        WINDOW_BACKGROUND, WINDOW_BORDER, WINDOW_TITLE,
        TEXT_NORMAL, TEXT_ACTIVE, TEXT_SELECTED, TEXT_HIGHLIGHT,
        FIELD_ACTIVE, FIELD_INACTIVE, FIELD_SELECTED,
        SUCCESS, WARNING, ERROR, INFO,
        COMMAND, PATH, STRING,
        ACCENT1, ACCENT2, DIM, BOLD,
        // Retained for parity even though the immediate-mode shell has no menu bar.
        MENU_TEXT, MENU_HIGHLIGHTED, MENU_MNEMONIC, MENU_DISABLED,
        LABEL, STATUS
    }

    private final String           name;
    private final String           description;
    private final Map<Slot, Style> styles;

    // Raised surfaces and semantic tints -- BACKGROUND colours, not text styles.
    //
    // The model is the opencode theme's: areas of the console are separated by painting their
    // background one small step away from the base (a "raised" surface), and a notice is painted
    // with a dark, desaturated wash of its own semantic hue, the accent staying in the text on
    // top. Surfaces hold banners, step strips and the user's own lines; tints hold success,
    // warning and error notices. They are composed onto an element's style where the element is
    // rendered, which is why they are colours rather than styles.
    private final Color surface;
    private final Color surfaceStrong;
    private final Color successBg;
    private final Color warningBg;
    private final Color errorBg;

    private TuiTheme(Builder b) {
        this.name          = b.name;
        this.description   = b.description;
        this.styles        = Collections.unmodifiableMap(new EnumMap<>(b.styles));
        this.surface       = b.surface;
        this.surfaceStrong = b.surfaceStrong;
        this.successBg     = b.successBg;
        this.warningBg     = b.warningBg;
        this.errorBg       = b.errorBg;
    }

    /**
     * Starts a theme.
     *
     * @param name        the name the theme is chosen by
     * @param description what the theme looks like, as the theme listing shows it
     * @return a builder that needs every style group given before {@link Builder#build()}
     */
    public static Builder named(String name, String description) {
        return new Builder(name, description);
    }

    // Getters
    public String getName() { return name; }
    public String getDescription() { return description; }

    // Window elements
    public Style getWindowBackground() { return styles.get(Slot.WINDOW_BACKGROUND); }
    public Style getWindowBorder() { return styles.get(Slot.WINDOW_BORDER); }
    public Style getWindowTitle() { return styles.get(Slot.WINDOW_TITLE); }

    // Text elements
    public Style getTextNormal() { return styles.get(Slot.TEXT_NORMAL); }
    public Style getTextActive() { return styles.get(Slot.TEXT_ACTIVE); }
    public Style getTextSelected() { return styles.get(Slot.TEXT_SELECTED); }
    public Style getTextHighlight() { return styles.get(Slot.TEXT_HIGHLIGHT); }

    // Field elements
    public Style getFieldActive() { return styles.get(Slot.FIELD_ACTIVE); }
    public Style getFieldInactive() { return styles.get(Slot.FIELD_INACTIVE); }
    public Style getFieldSelected() { return styles.get(Slot.FIELD_SELECTED); }

    // Semantic colors
    public Style getSuccess() { return styles.get(Slot.SUCCESS); }
    public Style getWarning() { return styles.get(Slot.WARNING); }
    public Style getError() { return styles.get(Slot.ERROR); }
    public Style getInfo() { return styles.get(Slot.INFO); }
    public Style getCommand() { return styles.get(Slot.COMMAND); }
    public Style getPath() { return styles.get(Slot.PATH); }
    public Style getString() { return styles.get(Slot.STRING); }

    // Accent colors
    public Style getAccent1() { return styles.get(Slot.ACCENT1); }
    public Style getAccent2() { return styles.get(Slot.ACCENT2); }
    public Style getDim() { return styles.get(Slot.DIM); }
    public Style getBold() { return styles.get(Slot.BOLD); }

    // Menu colors
    public Style getMenuText() { return styles.get(Slot.MENU_TEXT); }
    public Style getMenuHighlighted() { return styles.get(Slot.MENU_HIGHLIGHTED); }
    public Style getMenuMnemonic() { return styles.get(Slot.MENU_MNEMONIC); }
    public Style getMenuDisabled() { return styles.get(Slot.MENU_DISABLED); }

    // Status and labels
    public Style getLabel() { return styles.get(Slot.LABEL); }
    public Style getStatus() { return styles.get(Slot.STATUS); }

    // Raised surfaces and semantic tints (background colours; may be null for a theme that
    // declares none, in which case nothing is painted behind the element)
    public Color getSurface()       { return surface; }
    public Color getSurfaceStrong() { return surfaceStrong; }
    public Color getSuccessBg()     { return successBg; }
    public Color getWarningBg()     { return warningBg; }
    public Color getErrorBg()       { return errorBg; }

    /**
     * Collects a theme's styles group by group.
     *
     * <p>Every style group is required: a slot left empty would be drawn with no style at all,
     * which on most terminals is indistinguishable from a deliberate choice. The background groups
     * -- {@link #surfaces} and {@link #tints} -- may be left out, and a theme without them paints
     * nothing behind its elements.</p>
     *
     * <p>Not thread-safe; build a theme on one thread and share the result.</p>
     */
    public static final class Builder {

        private final String           name;
        private final String           description;
        private final Map<Slot, Style> styles = new EnumMap<>(Slot.class);

        private Color surface;
        private Color surfaceStrong;
        private Color successBg;
        private Color warningBg;
        private Color errorBg;

        private Builder(String name, String description) {
            this.name        = name;
            this.description = description;
        }

        /** The window's background, its border and its title. */
        public Builder window(Style background, Style border, Style title) {
            styles.put(Slot.WINDOW_BACKGROUND, background);
            styles.put(Slot.WINDOW_BORDER, border);
            styles.put(Slot.WINDOW_TITLE, title);
            return this;
        }

        /** Body text: normal, active, selected and highlighted. */
        public Builder text(Style normal, Style active, Style selected, Style highlight) {
            styles.put(Slot.TEXT_NORMAL, normal);
            styles.put(Slot.TEXT_ACTIVE, active);
            styles.put(Slot.TEXT_SELECTED, selected);
            styles.put(Slot.TEXT_HIGHLIGHT, highlight);
            return this;
        }

        /** Input fields: active, inactive and selected. */
        public Builder fields(Style active, Style inactive, Style selected) {
            styles.put(Slot.FIELD_ACTIVE, active);
            styles.put(Slot.FIELD_INACTIVE, inactive);
            styles.put(Slot.FIELD_SELECTED, selected);
            return this;
        }

        /** The four kinds of notice: success, warning, error and info. */
        public Builder notices(Style success, Style warning, Style error, Style info) {
            styles.put(Slot.SUCCESS, success);
            styles.put(Slot.WARNING, warning);
            styles.put(Slot.ERROR, error);
            styles.put(Slot.INFO, info);
            return this;
        }

        /** Commands, paths and quoted strings. */
        public Builder code(Style command, Style path, Style string) {
            styles.put(Slot.COMMAND, command);
            styles.put(Slot.PATH, path);
            styles.put(Slot.STRING, string);
            return this;
        }

        /** The two accents, dimmed text and bold text. */
        public Builder accents(Style accent1, Style accent2, Style dim, Style bold) {
            styles.put(Slot.ACCENT1, accent1);
            styles.put(Slot.ACCENT2, accent2);
            styles.put(Slot.DIM, dim);
            styles.put(Slot.BOLD, bold);
            return this;
        }

        /** Menu entries: text, highlighted, mnemonic and disabled. */
        public Builder menu(Style text, Style highlighted, Style mnemonic, Style disabled) {
            styles.put(Slot.MENU_TEXT, text);
            styles.put(Slot.MENU_HIGHLIGHTED, highlighted);
            styles.put(Slot.MENU_MNEMONIC, mnemonic);
            styles.put(Slot.MENU_DISABLED, disabled);
            return this;
        }

        /** Labels and the status line. */
        public Builder labels(Style label, Style status) {
            styles.put(Slot.LABEL, label);
            styles.put(Slot.STATUS, status);
            return this;
        }

        /** The raised surface and the stronger one, as background colours. */
        public Builder surfaces(Color surface, Color surfaceStrong) {
            this.surface       = surface;
            this.surfaceStrong = surfaceStrong;
            return this;
        }

        /** The washes success, warning and error notices are painted on, as background colours. */
        public Builder tints(Color success, Color warning, Color error) {
            this.successBg = success;
            this.warningBg = warning;
            this.errorBg   = error;
            return this;
        }

        /**
         * The theme.
         *
         * @return the theme
         * @throws IllegalStateException when a style group was not given
         */
        public TuiTheme build() {
            Set<Slot> missing = EnumSet.allOf(Slot.class);
            missing.removeAll(styles.keySet());
            if (!missing.isEmpty()) {
                throw new IllegalStateException(
                        "Theme '" + name + "' gives no style for " + missing + ".");
            }
            return new TuiTheme(this);
        }
    }
}
