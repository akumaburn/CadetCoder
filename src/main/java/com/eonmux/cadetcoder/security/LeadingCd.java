package com.eonmux.cadetcoder.security;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The {@code cd DIR &&} a command line may start with, and the directory the rest then runs in.
 *
 * <p>{@code DIR} is followed only when it is absolute or starts with {@code ./}, so {@code CDPATH}
 * does not apply, and when it is an existing directory, so the {@code cd} succeeds before
 * {@code &&} runs the rest.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
final class LeadingCd {

    private LeadingCd() {
    }

    /**
     * @param line a parsed line with at least one segment
     * @return whether its first command is a {@code cd}
     */
    static boolean startsWithCd(ShellCommandLine line) {
        ShellCommandLine.Segment first = line.segments().get(0);
        return !first.isEmpty() && "cd".equals(first.tokens().get(0));
    }

    /**
     * The directory the line runs in after its leading {@code cd}.
     *
     * @param line  a parsed line that starts with {@code cd}
     * @param start the directory the line starts in
     * @return the directory, or {@code null} when it is not certain the {@code cd} succeeds before
     *         the rest runs
     */
    static Path directoryAfter(ShellCommandLine line, Path start) {
        return "&&".equals(line.operatorAfter(0)) ? afterCd(line.segments().get(0), start) : null;
    }

    /** The directory {@code cd DIR} moves to, when it certainly succeeds; otherwise {@code null}. */
    private static Path afterCd(ShellCommandLine.Segment segment, Path from) {
        List<String> tokens = segment.tokens();
        if (tokens.size() != 2 || !tokens.get(0).equals("cd") || !segment.redirects().isEmpty()
            || segment.isHidden(1)) {
            return null;
        }
        String target = tokens.get(1);
        if (!target.startsWith("/") && !target.startsWith("./")) {
            return null; // bash searches CDPATH first
        }
        Path directory = PlainPath.resolve(target, from);
        return directory != null && Files.isDirectory(directory) ? directory : null;
    }
}
