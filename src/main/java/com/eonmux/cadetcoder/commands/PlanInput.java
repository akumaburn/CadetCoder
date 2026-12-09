package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.util.Scanner;

/**
 * What is typed at the {@code plan>} prompt: reading a line of it, and telling a step of the plan
 * from the words that finish it.
 *
 * <p>Thread-safe: it holds no state.</p>
 */
final class PlanInput {

    private PlanInput() {
    }

    /**
     * Reads a line of interactive input. Under the TUI it uses the TUI-aware
     * {@link OutputRouter} (blocking on the shell's prompt line, so plan mode works inside the
     * immediate-mode shell where {@code System.in} is owned by JLine); otherwise it reads from
     * the supplied console scanner, which wraps the configurable input stream and lets tests
     * inject input.
     *
     * <p>Returns {@code null} to signal end-of-input. This happens when the scanner is exhausted
     * (no next line) and when the console fallback yields an empty or
     * blank line. {@link OutputRouter#getUserInput(String)} returns {@code ""} (not {@code null})
     * when no real console is attached, and an exhausted {@link Scanner} on an empty stream would
     * otherwise let the caller's read loop append blanks and spin forever. Collapsing that empty
     * fallback to {@code null} here gives the loop a single, unambiguous EOF guard so it always
     * terminates instead of busy-looping on the same empty input.
     *
     * @param prompt         what to show before the line is typed
     * @param consoleScanner the console's scanner, or {@code null} under the TUI
     * @return the line, or {@code null} at the end of input
     */
    static String line(String prompt, Scanner consoleScanner) {
        if (OutputRouter.getInstance().isRouting()) {
            String routed = OutputRouter.getInstance().getUserInput(prompt);
            // The router's no-console fallback returns "" rather than null; treat that (and any
            // null) as EOF so the plan loop cannot spin on a stream that never blocks.
            return isBlank(routed) ? null : routed;
        }
        UnifiedOutput.print(prompt);
        if (consoleScanner == null || !consoleScanner.hasNextLine()) {
            return null;
        }
        String line = consoleScanner.nextLine();
        return isBlank(line) ? null : line;
    }

    /**
     * @return {@code true} when the value is {@code null} or contains only whitespace. Used as the
     * end-of-input / blank-line guard for the plan-input loop.
     */
    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * Whether a line typed at the {@code plan>} prompt means "that is the plan".
     *
     * <h2>Why the prefix has to be allowed for</h2>
     *
     * <p>Entering plan mode prints "use '<i>prefix</i>plan --exit' to exit plan mode", and the
     * prefix is {@code /} in the shell and {@code cadet } on the command line. A check that matched
     * only the bare spelling would append the exact line the tool had just told the user to type to
     * their plan, as though it were a step of it.</p>
     *
     * <p>Matched whole rather than by prefix: "plan the migration in two phases" is a plan, and
     * "we are done when the tests pass" is a step, so a line that merely BEGINS with one of these
     * words is not a way out.</p>
     *
     * @param line what was typed, already trimmed of surrounding space or not
     * @return {@code true} when the plan is finished and should be acted on
     */
    static boolean saysTheyAreFinished(String line) {
        if (line == null) {
            return false;
        }
        String said = line.trim();
        if (said.equalsIgnoreCase("done") || said.equalsIgnoreCase("exit")) {
            return true;
        }
        String withoutPrefix = said.startsWith("/") ? said.substring(1)
                             : said.regionMatches(true, 0, "cadet ", 0, "cadet ".length())
                               ? said.substring("cadet ".length()).trim()
                               : said;
        return withoutPrefix.equalsIgnoreCase("plan --exit")
               || withoutPrefix.equalsIgnoreCase("plan -e");
    }
}
