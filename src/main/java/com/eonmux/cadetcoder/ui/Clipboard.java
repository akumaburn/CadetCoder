package com.eonmux.cadetcoder.ui;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Clipboard helpers for the TUI. Provides two complementary ways of getting text out of
 * the terminal:
 *
 * <ul>
 *   <li>{@link #osc52(String)} builds an OSC-52 terminal escape sequence. The <em>caller</em>
 *       is responsible for writing the returned string to the terminal; this class never
 *       touches stdout/stderr itself.</li>
 *   <li>{@link #systemCopy(String)} performs a best-effort copy to the host OS clipboard by
 *       spawning a small platform tool and feeding the text on its stdin.</li>
 * </ul>
 *
 * <p>Immutable: it holds the platform it copies on and what runs the platform's tools. The tools
 * are a port, so a test can see which tool would be run with what, without anything reaching the
 * real clipboard.</p>
 *
 * <p><strong>Security:</strong> the clipboard contents may be sensitive. None of these methods
 * print, log, or otherwise echo the supplied text. The spawned process has its stdout and
 * stderr discarded, and the text only ever travels over the child process's stdin.</p>
 */
public final class Clipboard {

    /** Escape (ESC, 0x1B) introducing the OSC sequence. */
    private static final char ESC = '\u001b';

    /** Bell (BEL, 0x07) terminating the OSC sequence (the "ST" string terminator). */
    private static final char BEL = '\u0007';

    /** Prefix of an OSC-52 "set clipboard" sequence: {@code ESC ] 52 ; c ;}. */
    private static final String OSC52_PREFIX = ESC + "]52;c;";

    /** Maximum time to wait for a spawned clipboard tool before giving up. */
    private static final long PROCESS_TIMEOUT_SECONDS = 2L;

    /** What runs a clipboard tool, or the locator that looks for one. */
    @FunctionalInterface
    public interface Tools {

        /**
         * Runs a tool with {@code input} on its stdin.
         *
         * @param command the full command line
         * @param input   the bytes written to the tool's stdin before it is closed
         * @return whether the tool ran and exited {@code 0}; never throws
         */
        boolean exitsCleanly(List<String> command, byte[] input);
    }

    /** The {@code os.name} the tools are chosen for, lower-cased. */
    private final String os;

    /** What runs the tools. */
    private final Tools  tools;

    /**
     * @param osName the platform's {@code os.name}, which decides the tools tried
     * @param tools  what runs them
     */
    public Clipboard(String osName, Tools tools) {
        this.os    = Objects.requireNonNull(osName, "osName").toLowerCase(Locale.ROOT);
        this.tools = Objects.requireNonNull(tools, "tools");
    }

    /**
     * @return a clipboard on this machine's platform, spawning its tools as processes
     */
    public static Clipboard ofThisMachine() {
        return new Clipboard(System.getProperty("os.name", ""), Clipboard::spawned);
    }

    /**
     * Builds the full OSC-52 escape sequence that sets the system clipboard (selection
     * {@code "c"}) to {@code text}.
     *
     * <p>Format: {@code ESC ] 52 ; c ; <base64(UTF-8 bytes of text)> BEL}, where {@code ESC}
     * is {@code 0x1B} and {@code BEL} is {@code 0x07}. The base64 is the standard
     * (RFC 4648) encoding of the UTF-8 bytes of {@code text}.</p>
     *
     * <p>Returns an empty string if {@code text} is {@code null} or empty.</p>
     *
     * <p>Note: very large selections may exceed some terminals' OSC-52 length limits; this
     * method does not chunk or cap the payload.</p>
     *
     * @param text the text to place on the clipboard; may be {@code null}
     * @return the OSC-52 sequence, or {@code ""} for null/empty input
     */
    public static String osc52(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String encoded = Base64.getEncoder()
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
        return OSC52_PREFIX + encoded + BEL;
    }

    /**
     * Best-effort copy to the OS clipboard by spawning a platform tool and feeding
     * {@code text} to it on stdin.
     *
     * <p>The tools tried, in order, by platform:</p>
     * <ul>
     *   <li>macOS: {@code pbcopy}</li>
     *   <li>Windows: {@code clip}</li>
     *   <li>Linux/other: {@code wl-copy} (Wayland), then
     *       {@code xclip -selection clipboard}, then {@code xsel --clipboard --input}</li>
     * </ul>
     *
     * <p>Returns {@code true} as soon as a tool is found and exits {@code 0}; returns
     * {@code false} if no tool succeeds. Never throws; a missing binary, spawn failure, or
     * timeout simply moves on to the next candidate (or returns {@code false}).</p>
     *
     * <p>The child's stdout and stderr are discarded and the text is never printed or logged.</p>
     *
     * @param text the text to copy; {@code null} or empty is treated as a no-op success-free call
     * @return {@code true} if a tool was found and exited {@code 0}, {@code false} otherwise
     */
    public boolean systemCopy(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        byte[] input = text.getBytes(StandardCharsets.UTF_8);
        for (List<String> command : clipboardCommands()) {
            if (tools.exitsCleanly(command, input)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether any supported system clipboard tool appears available on this machine.
     *
     * <p>The check is cheap: it probes {@code PATH} for the candidate binaries using the
     * platform's locator ({@code where} on Windows, {@code command -v} elsewhere). Never
     * throws.</p>
     *
     * @return {@code true} if at least one candidate tool is locatable, {@code false} otherwise
     */
    public boolean hasSystemClipboard() {
        for (List<String> command : clipboardCommands()) {
            String tool = command.get(0);
            if (isOnPath(tool)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Internal helpers
    // ------------------------------------------------------------------

    /**
     * The ordered list of clipboard tool invocations appropriate to the current OS. Each entry
     * is a full command line; index 0 is the binary name used for PATH probing.
     */
    private List<List<String>> clipboardCommands() {
        if (os.contains("mac") || os.contains("darwin")) {
            return List.of(List.of("pbcopy"));
        }
        if (os.contains("win")) {
            return List.of(List.of("clip"));
        }
        // Linux and everything else: prefer Wayland, then X11 tools.
        return List.of(
                List.of("wl-copy"),
                List.of("xclip", "-selection", "clipboard"),
                List.of("xsel", "--clipboard", "--input"));
    }

    /**
     * Cheaply checks whether {@code tool} resolves on the system {@code PATH}. Uses
     * {@code where} on Windows and {@code command -v} elsewhere. Never throws.
     */
    private boolean isOnPath(String tool) {
        List<String> locator = os.contains("win")
                ? List.of("where", tool)
                : List.of("sh", "-c", "command -v " + tool);
        // The locator does not read stdin; it is closed at once so nothing can block on it.
        return tools.exitsCleanly(locator, new byte[0]);
    }

    /**
     * Runs a tool as a process, with {@code input} on its stdin and its output discarded.
     *
     * <p>A tool that cannot be started, cannot be fed, or does not finish within
     * {@link #PROCESS_TIMEOUT_SECONDS} is not a working clipboard on this machine, which is the
     * answer this gives rather than an error. None of these failures may surface the input in a
     * message, because the input may be the clipboard's contents.</p>
     *
     * @param command the full command line
     * @param input   the bytes written to the tool's stdin before it is closed
     * @return whether the tool ran and exited {@code 0}
     */
    private static boolean spawned(List<String> command, byte[] input) {
        Process process;
        try {
            process = new ProcessBuilder(command)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException | SecurityException | UnsupportedOperationException notStarted) {
            return false;
        }
        try {
            // Closing stdin is the end of input the tool waits for.
            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(input);
            }
            return finishedWithSuccess(process);
        } catch (IOException notFed) {
            process.destroyForcibly();
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return false;
        }
    }

    /** Waits a bounded time for {@code process}, killing it when the time runs out. */
    private static boolean finishedWithSuccess(Process process) throws InterruptedException {
        if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return false;
        }
        return process.exitValue() == 0;
    }
}
