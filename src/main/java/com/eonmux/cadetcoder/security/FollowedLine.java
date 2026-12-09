package com.eonmux.cadetcoder.security;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether the shell reads a line only in ways {@link ProgramFiles} follows.
 *
 * <p>Quote-aware, because what a character does depends on whether it is quoted: a {@code |}
 * inside {@code grep -E "a|b"} is text, and {@code ${PIPESTATUS[0]}} inside double quotes is a
 * variable, not a pattern.</p>
 *
 * <p>Not thread-safe: one instance reads one line, and {@link #isFollowed} makes and drops it.</p>
 */
final class FollowedLine {

    /** Characters that, outside quotes, make the shell read a line in a way this does not follow. */
    private static final String UNFOLLOWED_UNQUOTED = "{}*?[]~<()#";

    /** A variable's name. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /** The expansions of a variable this follows: {@code ${NAME}} and {@code ${NAME[0]}}. */
    private static final Pattern BRACED = Pattern.compile("\\$\\{[A-Za-z_][A-Za-z0-9_]*(\\[[0-9]+])?}");

    private final String line;

    /** The quote the reading is inside, or {@code 0} outside quotes. */
    private char quote;

    /** The index of the next character to read. */
    private int at;

    private FollowedLine(String line) {
        this.line = line;
    }

    /**
     * @param line a command line
     * @return whether every character of it is read in a way this follows
     */
    static boolean isFollowed(String line) {
        return new FollowedLine(line).readAll();
    }

    private boolean readAll() {
        while (at < line.length()) {
            if (!read(line.charAt(at))) {
                return false;
            }
        }
        return quote == 0;
    }

    /**
     * Reads the character at {@link #at} and moves past it.
     *
     * @param c the character
     * @return whether the line is still followed
     */
    private boolean read(char c) {
        if (isNeverFollowed(c)) {
            return false;
        }
        if (quote == '\'') {
            // Nothing is special inside single quotes, as in grep -E '\.sh$'.
            quote = c == '\'' ? 0 : quote;
            at++;
            return true;
        }
        if (c == '$') {
            return skipExpansion();
        }
        if (quote == '"') {
            quote = c == '"' ? 0 : quote;
            at++;
            return true;
        }
        return readUnquoted(c);
    }

    /**
     * Whether a character is read in a way this does not follow wherever it stands: a line break,
     * a NUL or another control character outside quotes, and outside single quotes a backslash, a
     * backtick or a {@code !}.
     */
    private boolean isNeverFollowed(char c) {
        if (c == '\r' || c == '\n' || c == 0 || (quote == 0 && Character.isISOControl(c))) {
            return true;
        }
        return quote != '\'' && (c == '\\' || c == '`' || c == '!');
    }

    private boolean skipExpansion() {
        int end = expansionEnd(line, at);
        if (end < 0) {
            return false;
        }
        at = end;
        return true;
    }

    private boolean readUnquoted(char c) {
        if (c == '\'' || c == '"') {
            quote = c;
            at++;
            return true;
        }
        if (UNFOLLOWED_UNQUOTED.indexOf(c) >= 0) {
            return false;
        }
        int next = afterUnquoted(c);
        if (next < 0) {
            return false;
        }
        at = next;
        return true;
    }

    /**
     * Where reading goes on after an unquoted character.
     *
     * @param c the character at {@link #at}
     * @return the index after it, or {@code -1} where the shell reads it in a way this does not
     *         follow: {@code ;;}, a lone {@code &}, {@code |&} and the redirections
     *         {@link #redirectionEnd} refuses
     */
    private int afterUnquoted(char c) {
        switch (c) {
            case ';':
                return followedBy(';') ? -1 : at + 1;
            case '&':
                return followedBy('&') ? at + 2 : -1;
            case '|':
                return followedBy('&') ? -1 : at + 1;
            case '>':
                return redirectionEnd(line, at);
            default:
                return at + 1;
        }
    }

    private boolean followedBy(char c) {
        return at + 1 < line.length() && line.charAt(at + 1) == c;
    }

    /**
     * Where a {@code >} or {@code >>} ends, or {@code -1} for one this does not follow.
     *
     * <p>{@code >|} replaces a file that {@code noclobber} protects, and {@code >&WORD} sends both
     * streams to a file the parser does not see as one. The one {@code >&} followed is a
     * redirection between numbered streams, such as {@code 2>&1}.</p>
     */
    private static int redirectionEnd(String line, int at) {
        int next = at + 1;
        if (next < line.length() && line.charAt(next) == '>') {
            next++;
        }
        if (next < line.length() && line.charAt(next) == '|') {
            return -1;
        }
        if (next >= line.length() || line.charAt(next) != '&') {
            return next;
        }
        boolean descriptorBefore = at > 0 && Character.isDigit(line.charAt(at - 1));
        boolean longDescriptor   = at > 1 && descriptorBefore && Character.isDigit(line.charAt(at - 2));
        int     digit            = next + 1;
        boolean oneDigitAfter    = digit < line.length() && Character.isDigit(line.charAt(digit))
                                   && (digit + 1 >= line.length()
                                       || !Character.isDigit(line.charAt(digit + 1)));
        return oneDigitAfter && !longDescriptor ? digit + 1 : -1;
    }

    /**
     * Where an expansion that starts at {@code $} ends, or {@code -1} for one this does not
     * follow, such as {@code $(...)}, {@code $((...))} or {@code ${NAME:-...}}.
     */
    private static int expansionEnd(String line, int at) {
        if (at + 1 >= line.length()) {
            return -1;
        }
        char next = line.charAt(at + 1);
        if ("?#@*$!-".indexOf(next) >= 0 || Character.isDigit(next)) {
            return at + 2;
        }
        Matcher braced = BRACED.matcher(line).region(at, line.length());
        if (braced.lookingAt()) {
            return braced.end();
        }
        Matcher name = NAME.matcher(line).region(at + 1, line.length());
        return name.lookingAt() ? name.end() : -1;
    }
}
