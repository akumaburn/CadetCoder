package com.eonmux.cadetcoder.security;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A dotenv file as {@code read} shows it: which variables it sets, and none of their values.
 *
 * <h2>Why it is shown at all</h2>
 *
 * <p>A {@code .env} file was refused outright, so a model that had to write a script reading it
 * could not learn which variables the project uses, and spent turns asking the database and the
 * containers instead. What it needs is the names. The values are what make the file a credential,
 * and they are never shown: whatever the model reads is sent to the provider, kept in the
 * transcript and written to the session log.</p>
 *
 * <h2>What is hidden</h2>
 *
 * <ul>
 *   <li>Every value. A value is replaced by its length, so a set variable and an empty one can be
 *       told apart.</li>
 *   <li>Every comment that is not a commented-out assignment, because a comment is where an old
 *       password is kept as often as an explanation.</li>
 *   <li>Every other line, such as the continuation of a quoted value that spans lines.</li>
 * </ul>
 *
 * <p>Stateless and thread-safe.</p>
 */
public final class EnvironmentFileMask {

    /** {@code KEY=value} or {@code export KEY=value}, with the spacing dotenv files use. */
    private static final Pattern ASSIGNMENT =
            Pattern.compile("^(\\s*)(export\\s+)?([A-Za-z_][A-Za-z0-9_.\\-]*)(\\s*=\\s*)(.*)$");

    private EnvironmentFileMask() {
    }

    /**
     * @param lines the file's lines
     * @return the same number of lines, each with nothing secret left in it
     */
    public static List<String> masked(List<String> lines) {
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(maskedLine(line));
        }
        return out;
    }

    /**
     * @param line one line of a dotenv file
     * @return the line with its value or its text hidden
     */
    static String maskedLine(String line) {
        if (line == null || line.isBlank()) {
            return line == null ? "" : line;
        }
        String trimmed = line.stripLeading();
        if (trimmed.startsWith("#")) {
            String  indent    = line.substring(0, line.length() - trimmed.length());
            Matcher commented = ASSIGNMENT.matcher(trimmed.substring(1));
            return commented.matches() ? indent + "#" + assignment(commented)
                                       : indent + "# <comment hidden>";
        }
        Matcher assignment = ASSIGNMENT.matcher(line);
        return assignment.matches() ? assignment(assignment) : "<line hidden>";
    }

    private static String assignment(Matcher matched) {
        String indent = matched.group(1);
        String export = matched.group(2) == null ? "" : matched.group(2);
        return indent + export + matched.group(3) + matched.group(4) + hidden(matched.group(5));
    }

    /** What stands in for a value: nothing for an empty one, its length otherwise. */
    private static String hidden(String raw) {
        String value = unquoted(raw.strip());
        if (value.isEmpty()) {
            return "";
        }
        return "<hidden, " + value.length() + (value.length() == 1 ? " character>" : " characters>");
    }

    private static String unquoted(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last  = value.charAt(value.length() - 1);
            if ((first == '"' || first == '\'') && last == first) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
