package com.eonmux.cadetcoder.commands;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * What a paste is: a short line worth editing in place, a block too big to read at the prompt, or
 * the path of a dropped file -- and how each is written into a marker.
 *
 * <p>Decided from the text alone, so the questions can be asked without anything having been kept.
 * What a marker stands for once it is issued is {@link ShellPastes}'s to remember.</p>
 *
 * <p>Stateless, and so safe to call from any thread.</p>
 */
final class PastedText {

    /**
     * The longest paste still inserted as typed text.
     *
     * <p>Chosen so that a pasted path, URL or command line -- the pastes someone wants to see and
     * edit in place -- goes in as text, and a block of output does not.</p>
     */
    static final int MAX_INLINE_CHARS = 200;

    private PastedText() {
    }

    /**
     * Whether a paste goes in as a marker rather than as text.
     *
     * @param pasted what arrived
     * @return whether it is more than one line, or longer than {@link #MAX_INLINE_CHARS}
     */
    static boolean standsInFor(String pasted) {
        if (pasted == null || pasted.isEmpty()) {
            return false;
        }
        return pasted.indexOf('\n') >= 0 || pasted.indexOf('\r') >= 0
               || pasted.length() > MAX_INLINE_CHARS;
    }

    /**
     * The file a paste names, when it names one.
     *
     * <p>A terminal quotes a dropped path when it contains a space and adds a trailing space
     * either way, so both are taken off before the path is resolved.</p>
     *
     * @param pasted what arrived
     * @return the file, or {@code null} when the paste is not a path to one that exists
     */
    static Path droppedFile(String pasted) {
        if (pasted == null) {
            return null;
        }
        String text = pasted.strip();
        if (text.isEmpty() || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return null;
        }
        String unquoted = unquote(unquote(text, '\''), '"');
        if (unquoted.isEmpty()) {
            return null;
        }
        try {
            Path path = Path.of(unquoted);
            return Files.isRegularFile(path) ? path.toAbsolutePath() : null;
        } catch (InvalidPathException notAPath) {
            return null;
        }
    }

    /**
     * How a block of pasted text is described in its marker.
     *
     * @param text what was pasted
     * @return e.g. {@code "42 lines"} or {@code "1,203 characters"}
     */
    static String describe(String text) {
        String body  = text == null ? "" : text;
        int    lines = body.isEmpty() ? 0 : 1;
        for (int i = 0; i < body.length(); i++) {
            if (body.charAt(i) == '\n') {
                lines++;
            }
        }
        if (body.endsWith("\n")) {
            lines--; // the terminator of the last line, not a line of its own
        }
        if (lines > 1) {
            return lines + " lines";
        }
        return String.format("%,d characters", body.length());
    }

    /**
     * A path as a marker stands for it: quoted when it carries a space, so it survives as one
     * argument.
     *
     * @param path the dropped file's path
     * @return the path, quoted for a shell when it needs to be
     */
    static String quoteIfNeeded(String path) {
        return path.indexOf(' ') < 0 ? path : "'" + path.replace("'", "'\\''") + "'";
    }

    /** Takes one pair of matching quotes off a dropped path. */
    private static String unquote(String text, char quote) {
        return text.length() > 1 && text.charAt(0) == quote
               && text.charAt(text.length() - 1) == quote
               ? text.substring(1, text.length() - 1)
               : text;
    }
}
