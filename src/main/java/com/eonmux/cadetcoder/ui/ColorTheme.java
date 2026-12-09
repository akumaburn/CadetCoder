package com.eonmux.cadetcoder.ui;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Color theme definition for CLI output.
 * Each theme defines colors for different output types.
 *
 * <p>Immutable, and therefore safe to share between threads. Built through {@link #named}, so
 * every colour is set by the name of the role it plays rather than by its position in a list.</p>
 */
public final class ColorTheme {

    private static final String RESET = "\u001B[0m";
    private static final String BOLD  = "\u001B[1m";

    private final String name;
    private final String description;

    // ANSI foreground escapes, one per colour role
    private final Map<ColorType, String> foregrounds;

    // What colorize opens each role with: the foreground, emphasised for the two header roles
    private final Map<ColorType, String> openers;

    // BACKGROUND escapes, in the model of the opencode theme: banners and step strips sit on a
    // raised surface one step away from the base, and a notice sits on a dark tint of its own
    // semantic hue with the accent carried by the text on top. A null background means the theme
    // does not paint that kind of line at all -- the 16-colour themes define their colours against
    // whatever palette the terminal itself uses, so inventing backgrounds for them is exactly how
    // a low-contrast or garish combination gets made. Only truecolour themes paint.
    private final String surfaceBg;
    private final String surfaceStrongBg;
    private final String successBg;
    private final String warningBg;
    private final String errorBg;

    private ColorTheme(Builder builder) {
        this.name            = builder.name;
        this.description     = builder.description;
        this.foregrounds     = Map.copyOf(builder.foregrounds);
        this.openers         = openersFor(builder.foregrounds);
        this.surfaceBg       = builder.surfaceBg;
        this.surfaceStrongBg = builder.surfaceStrongBg;
        this.successBg       = builder.successBg;
        this.warningBg       = builder.warningBg;
        this.errorBg         = builder.errorBg;
    }

    /**
     * Starts a theme.
     *
     * @param name        the name the theme is chosen by
     * @param description one line saying what it looks like
     * @return a builder for the theme's colours
     */
    public static Builder named(String name, String description) {
        return new Builder(name, description);
    }

    private static Map<ColorType, String> openersFor(Map<ColorType, String> foregrounds) {
        Map<ColorType, String> openers = new EnumMap<>(foregrounds);
        openers.put(ColorType.HEADER, BOLD + foregrounds.get(ColorType.HEADER));
        openers.put(ColorType.SUBHEADER, BOLD + foregrounds.get(ColorType.SUBHEADER));
        openers.put(ColorType.BOLD, BOLD);
        openers.put(ColorType.NORMAL, "");
        return Map.copyOf(openers);
    }

    // Getters
    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getHeader() {
        return foregrounds.get(ColorType.HEADER);
    }

    public String getSubheader() {
        return foregrounds.get(ColorType.SUBHEADER);
    }

    public String getSuccess() {
        return foregrounds.get(ColorType.SUCCESS);
    }

    public String getWarning() {
        return foregrounds.get(ColorType.WARNING);
    }

    public String getError() {
        return foregrounds.get(ColorType.ERROR);
    }

    public String getInfo() {
        return foregrounds.get(ColorType.INFO);
    }

    public String getCommand() {
        return foregrounds.get(ColorType.COMMAND);
    }

    public String getString() {
        return foregrounds.get(ColorType.STRING);
    }

    public String getPath() {
        return foregrounds.get(ColorType.PATH);
    }

    public String getAccent1() {
        return foregrounds.get(ColorType.ACCENT1);
    }

    public String getAccent2() {
        return foregrounds.get(ColorType.ACCENT2);
    }

    public String getDim() {
        return foregrounds.get(ColorType.DIM);
    }

    public String getReset() {
        return RESET;
    }

    public String getBold() {
        return BOLD;
    }

    // Background escapes; null when this theme does not paint that kind of line
    public String getSurfaceBg()       { return surfaceBg; }
    public String getSurfaceStrongBg() { return surfaceStrongBg; }
    public String getSuccessBg()       { return successBg; }
    public String getWarningBg()       { return warningBg; }
    public String getErrorBg()         { return errorBg; }

    /**
     * Apply color to text based on type
     * In TUI mode, ANSI codes are disabled
     */
    public String colorize(String text, ColorType type) {
        if (text == null || text.isEmpty() || TuiMode.isActive()) {
            return text;
        }
        return openers.get(Objects.requireNonNull(type, "type")) + text + RESET;
    }

    /**
     * Color types for different output elements
     */
    public enum ColorType {
        HEADER,
        SUBHEADER,
        SUCCESS,
        WARNING,
        ERROR,
        INFO,
        COMMAND,
        STRING,
        PATH,
        ACCENT1,
        ACCENT2,
        DIM,
        BOLD,
        NORMAL
    }

    /**
     * Collects a theme's colours by role.
     *
     * <p>Every foreground role must be given before {@link #build()}; the backgrounds are optional,
     * because a theme that declares none paints nothing behind its lines.</p>
     *
     * <p>Not thread-safe; a builder belongs to the code assembling one theme.</p>
     */
    public static final class Builder {

        /** The roles {@link #build()} requires a foreground for. */
        private static final ColorType[] FOREGROUND_ROLES = {
                ColorType.HEADER, ColorType.SUBHEADER, ColorType.SUCCESS, ColorType.WARNING,
                ColorType.ERROR, ColorType.INFO, ColorType.COMMAND, ColorType.STRING,
                ColorType.PATH, ColorType.ACCENT1, ColorType.ACCENT2, ColorType.DIM};

        private final String                 name;
        private final String                 description;
        private final Map<ColorType, String> foregrounds = new EnumMap<>(ColorType.class);
        private       String                 surfaceBg;
        private       String                 surfaceStrongBg;
        private       String                 successBg;
        private       String                 warningBg;
        private       String                 errorBg;

        private Builder(String name, String description) {
            this.name        = Objects.requireNonNull(name, "name");
            this.description = description;
        }

        /**
         * @param header    the escape a header is coloured with (it is also made bold)
         * @param subheader the escape a subheader is coloured with (it is also made bold)
         * @return this builder
         */
        public Builder headers(String header, String subheader) {
            foregrounds.put(ColorType.HEADER, header);
            foregrounds.put(ColorType.SUBHEADER, subheader);
            return this;
        }

        /**
         * @param success the escape of a success notice
         * @param warning the escape of a warning
         * @param error   the escape of an error
         * @param info    the escape of an informational notice
         * @return this builder
         */
        public Builder notices(String success, String warning, String error, String info) {
            foregrounds.put(ColorType.SUCCESS, success);
            foregrounds.put(ColorType.WARNING, warning);
            foregrounds.put(ColorType.ERROR, error);
            foregrounds.put(ColorType.INFO, info);
            return this;
        }

        /**
         * @param command the escape of a command
         * @param string  the escape of a string literal
         * @param path    the escape of a path
         * @return this builder
         */
        public Builder code(String command, String string, String path) {
            foregrounds.put(ColorType.COMMAND, command);
            foregrounds.put(ColorType.STRING, string);
            foregrounds.put(ColorType.PATH, path);
            return this;
        }

        /**
         * @param accent1 the escape of a special highlight
         * @param accent2 the escape of a secondary highlight
         * @param dim     the escape of less important text
         * @return this builder
         */
        public Builder accents(String accent1, String accent2, String dim) {
            foregrounds.put(ColorType.ACCENT1, accent1);
            foregrounds.put(ColorType.ACCENT2, accent2);
            foregrounds.put(ColorType.DIM, dim);
            return this;
        }

        /**
         * @param surface       the background of a step strip
         * @param surfaceStrong the background of a banner
         * @return this builder
         */
        public Builder surfaces(String surface, String surfaceStrong) {
            this.surfaceBg       = surface;
            this.surfaceStrongBg = surfaceStrong;
            return this;
        }

        /**
         * @param success the background of a success notice
         * @param warning the background of a warning
         * @param error   the background of an error
         * @return this builder
         */
        public Builder tints(String success, String warning, String error) {
            this.successBg = success;
            this.warningBg = warning;
            this.errorBg   = error;
            return this;
        }

        /**
         * @return the theme
         * @throws IllegalStateException when a foreground role was not given
         */
        public ColorTheme build() {
            for (ColorType role : FOREGROUND_ROLES) {
                if (foregrounds.get(role) == null) {
                    throw new IllegalStateException(
                            "Theme '" + name + "' gives no colour for " + role + ".");
                }
            }
            return new ColorTheme(this);
        }
    }
}
