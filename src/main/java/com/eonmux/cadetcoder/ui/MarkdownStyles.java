package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Style;

import java.util.function.Function;

/**
 * The styles Markdown is drawn in, taken from a shell theme.
 *
 * <p>A missing theme, or a theme that leaves a slot empty, draws that element unstyled.</p>
 *
 * <p>Immutable, and so safe to share between threads.</p>
 */
final class MarkdownStyles {

    private final Style normal;
    private final Style h1;
    private final Style h2;
    private final Style h3;
    private final Style code;
    private final Style inlineCode;
    private final Style link;
    private final Style dim;
    private final Style bullet;

    /**
     * @param theme the shell theme, or {@code null} for no styling
     */
    MarkdownStyles(TuiTheme theme) {
        this.normal     = slot(theme, TuiTheme::getTextNormal);
        this.h1         = slot(theme, TuiTheme::getAccent1).bold();
        this.h2         = slot(theme, TuiTheme::getAccent2).bold();
        this.h3         = slot(theme, TuiTheme::getInfo).bold();
        this.code       = panelCode(theme);
        this.inlineCode = slot(theme, TuiTheme::getString);
        this.link       = slot(theme, TuiTheme::getAccent2).underlined();
        this.dim        = slot(theme, TuiTheme::getDim);
        this.bullet     = slot(theme, TuiTheme::getAccent1);
    }

    /** Ordinary text. */
    Style normal() {
        return normal;
    }

    /**
     * A heading's style.
     *
     * @param level the number of {@code #} it was written with; 3 and deeper share one style
     * @return the style
     */
    Style heading(int level) {
        if (level <= 1) {
            return h1;
        }
        return level == 2 ? h2 : h3;
    }

    /** The lines of a fenced code block. */
    Style code() {
        return code;
    }

    /** Code quoted inside a sentence. */
    Style inlineCode() {
        return inlineCode;
    }

    /** A link's text. */
    Style link() {
        return link;
    }

    /** Text that labels rather than says something, such as a code block's language. */
    Style dim() {
        return dim;
    }

    /** A list item's bullet or number. */
    Style bullet() {
        return bullet;
    }

    private static Style slot(TuiTheme theme, Function<TuiTheme, Style> slot) {
        Style style = theme == null ? null : slot.apply(theme);
        return style == null ? Style.EMPTY : style;
    }

    /**
     * The fenced-code style: the code colour on the raised surface when the theme declares one,
     * the code colour alone otherwise.
     *
     * <p>A fenced block sits on the raised surface, the way opencode sets its code blocks on a panel
     * one step above the background: the block's extent is visible without a rule or a gutter, and
     * nothing has to be cleaned out of the code when it is copied.</p>
     */
    private static Style panelCode(TuiTheme theme) {
        if (theme == null) {
            return Style.EMPTY;
        }
        Style base = slot(theme, TuiTheme::getString);
        return theme.getSurface() == null ? base : base.bg(theme.getSurface());
    }
}
