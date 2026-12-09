package com.eonmux.cadetcoder.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses the inline Markdown of one line into styled runs: {@code **bold**}, {@code *italic*},
 * {@code `code`}, {@code [text](url)} links and backslash escapes.
 *
 * <p>Emphasis follows conservative <em>flanking</em> rules, so identifiers and paths like
 * {@code my_file_name} or {@code a*b} are not accidentally italicised: an opening marker must follow
 * a boundary and precede a non-space, and a closing marker must follow a non-space and precede a
 * boundary. A marker that fails either test is kept as literal text.</p>
 *
 * <p>Immutable, and so safe to share between threads.</p>
 */
final class InlineMarkdown {

    /** The characters a backslash makes literal. */
    private static final String ESCAPABLE = "\\`*_{}[]()#+-.!~>";

    private final MarkdownStyles styles;

    InlineMarkdown(MarkdownStyles styles) {
        this.styles = styles;
    }

    /**
     * Parses one line.
     *
     * @param text the line, which may be {@code null}
     * @return the runs, in order; one empty run for an empty or {@code null} line
     */
    List<StyledRun> parse(String text) {
        if (text == null || text.isEmpty()) {
            return List.of(new StyledRun("", styles.normal(), null));
        }
        return new Scan(text).runs();
    }

    /** One pass over one line, collecting plain text until a construct interrupts it. */
    private final class Scan {
        private final String          s;
        private final StringBuilder   plain = new StringBuilder();
        private final List<StyledRun> runs  = new ArrayList<>();

        Scan(String s) {
            this.s = s;
        }

        List<StyledRun> runs() {
            int i = 0;
            while (i < s.length()) {
                int consumed = constructAt(i);
                if (consumed > 0) {
                    i += consumed;
                } else {
                    plain.append(s.charAt(i));
                    i++;
                }
            }
            flushPlain();
            return runs;
        }

        /** @return how many characters the construct opening at {@code i} took, or 0 for none */
        private int constructAt(int i) {
            char c = s.charAt(i);
            if (c == '\\') {
                return escape(i);
            }
            if (c == '`') {
                return code(i);
            }
            if (c == '[') {
                return link(i);
            }
            if (c == '*' || c == '_') {
                return emphasis(i);
            }
            return 0;
        }

        private int escape(int i) {
            if (i + 1 >= s.length() || ESCAPABLE.indexOf(s.charAt(i + 1)) < 0) {
                return 0;
            }
            plain.append(s.charAt(i + 1));
            return 2;
        }

        private int code(int i) {
            int close = s.indexOf('`', i + 1);
            if (close <= i) {
                return 0;
            }
            add(new StyledRun(s.substring(i + 1, close), styles.inlineCode(), null));
            return close + 1 - i;
        }

        private int link(int i) {
            int close = s.indexOf(']', i + 1);
            if (close <= i || close + 1 >= s.length() || s.charAt(close + 1) != '(') {
                return 0;
            }
            int paren = s.indexOf(')', close + 2);
            if (paren <= close) {
                return 0;
            }
            String url = s.substring(close + 2, paren).trim();
            add(new StyledRun(s.substring(i + 1, close), styles.link(), url.isEmpty() ? null : url));
            return paren + 1 - i;
        }

        /**
         * Emphasis opening at {@code i}, when it is a valid flanked run.
         *
         * @return the characters consumed, or 0 when the marker is literal text
         */
        private int emphasis(int i) {
            char    c            = s.charAt(i);
            boolean strong       = i + 1 < s.length() && s.charAt(i + 1) == c;
            String  marker       = String.valueOf(c).repeat(strong ? 2 : 1);
            int     contentStart = i + marker.length();
            if (!opensAt(i, contentStart)) {
                return 0;
            }
            int close = closingAfter(marker, contentStart);
            if (close < 0) {
                return 0;
            }
            add(new StyledRun(s.substring(contentStart, close),
                              strong ? styles.normal().bold() : styles.normal().italic(), null));
            return close + marker.length() - i;
        }

        /** Left-flanking: preceded by a boundary, followed by a non-space. */
        private boolean opensAt(int i, int contentStart) {
            char prev = i == 0 ? ' ' : s.charAt(i - 1);
            return !Character.isLetterOrDigit(prev)
                   && contentStart < s.length() && s.charAt(contentStart) != ' ';
        }

        /** The first right-flanking closing marker: preceded by a non-space, followed by a boundary. */
        private int closingAfter(String marker, int contentStart) {
            int close = s.indexOf(marker, contentStart);
            while (close > contentStart) {
                char before = s.charAt(close - 1);
                int  next   = close + marker.length();
                char after  = next < s.length() ? s.charAt(next) : ' ';
                if (before != ' ' && !Character.isLetterOrDigit(after)) {
                    return close;
                }
                close = s.indexOf(marker, close + 1);
            }
            return -1;
        }

        private void add(StyledRun run) {
            flushPlain();
            runs.add(run);
        }

        private void flushPlain() {
            if (plain.length() > 0) {
                runs.add(new StyledRun(plain.toString(), styles.normal(), null));
                plain.setLength(0);
            }
        }
    }
}
