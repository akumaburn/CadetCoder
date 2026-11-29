package com.eonmux.cadetcoder.util;

import java.util.Map;

/**
 * Rewrites the POSIX character classes of a regular expression in the form Java reads.
 *
 * <p>{@code grep}, {@code sed} and {@code awk} write a class of characters by name inside a
 * bracket expression: {@code [[:space:]]}, {@code [^[:alnum:]_]}. Java does not know that form. It
 * reads {@code [[:cntrl:]]} as a class of the characters {@code [ : c n t r l}, so a search for
 * control characters matched almost every line of a plain script, and the reader went on to strip
 * carriage returns that were never there. Java has the same classes under other names, such as
 * {@code \p{Cntrl}}, and this puts those names in their place.</p>
 *
 * <p>Only a name inside a bracket expression is rewritten, because that is the only place the
 * form means a class. A name the table does not hold is left as it was written.</p>
 */
public final class PosixClasses {

    private static final Map<String, String> JAVA_NAMES = Map.ofEntries(
            Map.entry("alnum", "\\p{Alnum}"), Map.entry("alpha", "\\p{Alpha}"),
            Map.entry("blank", "\\p{Blank}"), Map.entry("cntrl", "\\p{Cntrl}"),
            Map.entry("digit", "\\p{Digit}"), Map.entry("graph", "\\p{Graph}"),
            Map.entry("lower", "\\p{Lower}"), Map.entry("print", "\\p{Print}"),
            Map.entry("punct", "\\p{Punct}"), Map.entry("space", "\\p{Space}"),
            Map.entry("upper", "\\p{Upper}"), Map.entry("xdigit", "\\p{XDigit}"));

    private PosixClasses() {
    }

    /**
     * @param regex an expression that may use POSIX class names
     * @return the expression with every known class name inside a bracket in Java's form
     */
    public static String inJavaForm(String regex) {
        if (regex == null || !regex.contains("[:")) {
            return regex;
        }
        StringBuilder out   = new StringBuilder(regex.length());
        int           depth = 0;
        for (int at = 0; at < regex.length(); at++) {
            char c = regex.charAt(at);
            if (c == '\\' && at + 1 < regex.length()) {
                out.append(c).append(regex.charAt(++at));
                continue;
            }
            if (depth > 0 && regex.startsWith("[:", at)) {
                int    end  = regex.indexOf(":]", at + 2);
                String name = end < 0 ? null : regex.substring(at + 2, end);
                if (name != null && JAVA_NAMES.containsKey(name)) {
                    out.append(JAVA_NAMES.get(name));
                    at = end + 1;
                    continue;
                }
            }
            if (c == '[') {
                depth++;
            } else if (c == ']' && depth > 0) {
                depth--;
            }
            out.append(c);
        }
        return out.toString();
    }
}
