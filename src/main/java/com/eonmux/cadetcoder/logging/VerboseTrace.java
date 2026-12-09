package com.eonmux.cadetcoder.logging;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * The console half of the observability log: the timestamped lines a user sees with
 * {@code --verbose}.
 *
 * <p>Unlike the loggers' own problem reports, these are ordinary program output and go to the
 * bound {@link LogConsole}, so a worker's trace is collected with the rest of that worker's
 * output.</p>
 *
 * <p>Stateless and safe to call from any thread.</p>
 */
final class VerboseTrace {

    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private VerboseTrace() {
    }

    /**
     * Whether verbose tracing is on, read at the moment of use.
     *
     * <p>Loggers are cached per component, and commands are constructed as picocli subcommands
     * before the command line has been parsed; an answer captured when a logger was made could not
     * be switched on by {@code --verbose} however early it was applied. A missing or
     * half-initialised configuration does not start tracing.</p>
     *
     * @return whether the configured verbosity is at least verbose
     */
    static boolean isOn() {
        return LoggingConfiguration.current().map(LoggingConfiguration::isVerbose).orElse(false);
    }

    /**
     * @param text what the line says
     * @return the text behind the time of day, as every trace line starts
     */
    static String stamped(String text) {
        return "[" + LocalDateTime.now().format(TIMESTAMP_FORMAT) + "] " + text;
    }

    /**
     * Writes one trace line to the console.
     *
     * @param message the text, which must NOT carry a marker of its own
     * @param mark    the marker it carries
     */
    static void line(String message, LogConsole.Mark mark) {
        LoggingConfiguration.console().trace(message, mark);
    }

    /**
     * Writes a continuation line belonging to the trace line above it, indented rather than marked
     * so it reads as part of the entry it follows instead of as a new event.
     *
     * @param message the detail text
     */
    static void detail(String message) {
        line(message, LogConsole.Mark.NONE);
    }

    /**
     * As {@link #detail(String)}, for details that may not be there.
     *
     * @param details the detail text; nothing is written when it is {@code null} or empty
     */
    static void detailIfAny(String details) {
        if (details != null && !details.isEmpty()) {
            detail(details);
        }
    }

    /**
     * Shortens text for display.
     *
     * @param text      the text; may be {@code null}
     * @param maxLength the longest the result may be
     * @return the text, cut with an ellipsis when longer, or {@code "null"}
     */
    static String truncated(String text, int maxLength) {
        if (text == null) {
            return "null";
        }
        if (text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength - 3) + "...";
    }

    /**
     * Shortens a file path for display: the home directory as {@code ~}, and a long path as its
     * last two components.
     *
     * @param path the path; may be {@code null}
     * @return the path as it is shown
     */
    static String shortPath(String path) {
        if (path == null) {
            return "null";
        }
        String home  = System.getProperty("user.home");
        String shown = path.startsWith(home) ? "~" + path.substring(home.length()) : path;
        if (shown.length() > 50) {
            String[] parts = shown.split("/");
            if (parts.length > 3) {
                return ".../" + parts[parts.length - 2] + "/" + parts[parts.length - 1];
            }
        }
        return shown;
    }
}
