package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Style;

/**
 * A run of text in one style, as inline Markdown parses into.
 *
 * @param text  the text, never {@code null}
 * @param style the style it is drawn in
 * @param href  the address it links to, or {@code null} when it is not a link
 */
record StyledRun(String text, Style style, String href) {

    /**
     * The same text and link in another style.
     *
     * @param other the style to draw it in
     * @return the restyled run
     */
    StyledRun restyled(Style other) {
        return new StyledRun(text, other, href);
    }
}
