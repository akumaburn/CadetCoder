package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.PosixClasses;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * How the caller's pattern becomes the expression a search runs.
 *
 * <h2>Why the expression is bracketed before anything is put either side of it</h2>
 *
 * <p>Alternation binds more loosely than anything else in a regular expression, so wrapping by
 * plain concatenation does not wrap: {@code \b} + {@code cat|dog} + {@code \b} reads as "a
 * word-initial cat" or "a word-final dog", and a whole-word search for {@code cat|dog} matched
 * {@code catalog}. {@code -x} broke the same way, {@code ^cat|dog$} being "starts with cat" or
 * "ends with dog".</p>
 *
 * <p>The bracket is non-capturing, so it adds no group: a plain {@code (...)} would become
 * group one and renumber every back-reference the caller wrote behind it, which is a quieter
 * way of breaking the same search.</p>
 *
 * @param wholeWord     whether a match must be a whole word ({@code -w})
 * @param wholeLine     whether a match must be a whole line ({@code -x})
 * @param caseSensitive whether case is significant
 */
record GrepExpression(boolean wholeWord, boolean wholeLine, boolean caseSensitive) {

    /**
     * The pattern compiled with these options, or searched for as plain text when it is not an
     * expression at all.
     *
     * @param pattern the pattern as the caller meant it
     * @return the compiled pattern
     */
    Pattern compile(String pattern) {
        try {
            // grep's own class names, such as [[:space:]], in the form Java reads: see PosixClasses.
            return compiledFrom(PosixClasses.inJavaForm(pattern));
        } catch (PatternSyntaxException notAnExpression) {
            // Searched for as plain text instead of refused. A pattern that does not compile is by
            // definition not a working regular expression, so no search that works as one can
            // change meaning -- and what the caller wrote is almost always exactly what they meant
            // to find. Refused, `grep placeBuy(` costs a whole turn to be told its bracket is
            // unclosed, and the turn after that the search is abandoned rather than corrected.
            OutputFormatter.printWarning(
                    "'" + pattern + "' is not a regular expression ("
                    + notAnExpression.getDescription()
                    + "), so it was searched for as plain text. Write \\( for a literal bracket, "
                    + "\\. for a literal dot, and so on, to search for an expression instead.");
            return compiledFrom(Pattern.quote(pattern));
        }
    }

    /**
     * One pattern compiled with these options applied to it.
     *
     * @param regex the expression, already quoted if it is to be taken literally
     * @return the compiled pattern
     */
    private Pattern compiledFrom(String regex) {
        String withOptions = regex;
        if (wholeWord) {
            withOptions = "\\b" + grouped(withOptions) + "\\b";
        }
        if (wholeLine) {
            withOptions = "^" + grouped(withOptions) + "$";
        }
        int flags = caseSensitive ? 0 : Pattern.CASE_INSENSITIVE;
        if (wholeLine) {
            flags |= Pattern.MULTILINE;
        }
        return Pattern.compile(withOptions, flags);
    }

    /** One expression as a single term, without becoming a group anything can refer back to. */
    private static String grouped(String regex) {
        return "(?:" + regex + ")";
    }
}
