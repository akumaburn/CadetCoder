package com.eonmux.cadetcoder.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a command line into argv tokens, honoring single and double quotes so a quoted multi-word
 * argument survives as ONE token.
 *
 * <p>This is the one tokenizer, shared by every place a human- or model-authored line is turned
 * into {@code String[] args}. Copies kept by callers drift apart and the difference is invisible:
 * a split on whitespace alone hands {@code write notes.txt "hello world"} to {@code WriteCommand}
 * as four tokens, and the file is written with the content {@code hello}.</p>
 *
 * <p>Semantics:</p>
 * <ul>
 *   <li>Unquoted runs of whitespace separate tokens.</li>
 *   <li>A quote character opens a quoted run that ends at the next matching quote; the quotes
 *       themselves are removed. The other quote character is literal inside a quoted run.</li>
 *   <li>An unterminated quote consumes the rest of the line (lenient rather than an error, because
 *       the input is frequently model-authored and rejecting it would abort the turn).</li>
 *   <li>An empty quoted run ({@code ""}) is a real, empty token.</li>
 *   <li>A backslash follows the shell's rules. Inside double quotes it escapes {@code "},
 *       {@code \}, {@code $} and a backtick, and is kept before anything else. Outside quotes it
 *       escapes a quote, a backslash or whitespace, and is kept before anything else. Inside single
 *       quotes it is an ordinary character.</li>
 * </ul>
 *
 * <h2>Why a backslash is kept before other characters</h2>
 *
 * <p>The shell drops a backslash outside quotes before any character. Most arguments here are search
 * patterns and paths, where {@code kernel\(} and {@code a\.b} mean the backslash; dropping it would
 * change what is searched for. Only the characters that change how the line splits are escaped:
 * a model writing {@code "case \"kernel\""} means a quote inside the argument, and without this rule
 * the run would end at that quote and the pattern would be lost.</p>
 */
public final class CommandLineTokenizer {

    private CommandLineTokenizer() {
    }

    /**
     * Tokenizes {@code line} into argv.
     *
     * @param line the raw line (may be {@code null} or blank)
     * @return the tokens, never {@code null}; empty for a {@code null}/blank line
     */
    public static String[] tokenize(String line) {
        if (line == null || line.trim().isEmpty()) {
            return new String[0];
        }
        Scan scan = new Scan();
        for (int i = 0; i < line.length(); i++) {
            char next = i + 1 < line.length() ? line.charAt(i + 1) : 0;
            i += scan.take(line.charAt(i), next);
        }
        return scan.finish();
    }

    /** The tokens of one line so far, and where within a token the scan stands. Not thread-safe. */
    private static final class Scan {

        private final List<String>  tokens  = new ArrayList<>();
        private final StringBuilder current = new StringBuilder();
        private char                quote;
        private boolean             started;

        /**
         * Reads one character of the line.
         *
         * @param c    the character
         * @param next the character after it, or {@code 0} at the end of the line
         * @return how many characters after {@code c} were read together with it
         */
        int take(char c, char next) {
            if (c == '\\' && quote != '\'' && escapes(quote, next)) {
                current.append(next);
                started = true;
                return 1;
            }
            if (quote != 0) {
                takeQuoted(c);
            } else {
                takeUnquoted(c);
            }
            return 0;
        }

        private void takeQuoted(char c) {
            if (c == quote) {
                quote = 0;
            } else {
                current.append(c);
            }
        }

        private void takeUnquoted(char c) {
            if (c == '"' || c == '\'') {
                quote   = c;
                started = true;
            } else if (Character.isWhitespace(c)) {
                endToken();
            } else {
                current.append(c);
                started = true;
            }
        }

        private void endToken() {
            if (started) {
                tokens.add(current.toString());
                current.setLength(0);
                started = false;
            }
        }

        String[] finish() {
            endToken();
            return tokens.toArray(new String[0]);
        }
    }

    /**
     * Whether a backslash escapes the character after it.
     *
     * @param quote the quote the backslash is inside, or {@code 0} when it is outside quotes
     * @param next  the character after the backslash, or {@code 0} at the end of the line
     * @return whether the pair stands for {@code next} alone
     */
    private static boolean escapes(char quote, char next) {
        if (quote == '"') {
            return next == '"' || next == '\\' || next == '$' || next == '`';
        }
        return next == '"' || next == '\'' || next == '\\'
               || (next != 0 && Character.isWhitespace(next));
    }
}
