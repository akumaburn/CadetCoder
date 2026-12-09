package com.eonmux.cadetcoder.logging;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.function.LongFunction;

/**
 * One of a session's two log files, and the bound it is held to.
 *
 * <h2>Why it stops rather than rotating</h2>
 *
 * <p>A session log is one session's record read from the top; rotating it would discard the
 * beginning, which is the part that says what the session was asked to do. Stopping keeps a
 * complete account of a session up to the point the bound was reached, and the log says where
 * that was -- so a reader is never left believing a truncated record is a whole one.</p>
 *
 * <h2>Why both files are bounded and not just the readable one</h2>
 *
 * <p>The JSON copy beside the readable log is the LARGER of the two: it carries the whole of every
 * prompt and the whole of every request payload, where the readable log carries five hundred
 * characters of each. Applying {@code logging.maxSessionLogSize} to the readable log alone would
 * bound the smaller half and leave the half that actually grows to do so without limit. Each file
 * is held to the bound, which is what the setting says.</p>
 *
 * <h2>Why a line at a time</h2>
 *
 * <p>The JSON copy is written as JSON Lines -- one complete document per line -- rather than as
 * a pretty-printed header followed by pretty-printed objects. That mixture is neither a single
 * JSON document nor a document per line, so nothing could parse the file whose whole purpose is
 * being parsed; and stopping part-way through, which a bound must be able to do, would leave a
 * half-written structure behind. A line is a document, so a file that stops is a file that is
 * still readable to its last complete line.</p>
 *
 * <p>Not thread-safe: written by the session logger's writer thread, and by the thread that shuts
 * the logger down only once the writer has stopped.</p>
 */
final class BoundedLog {

    private final PrintWriter writer;
    private final long        maxBytes;
    private       long        written;
    private       boolean     full;

    BoundedLog(PrintWriter writer, long maxBytes) {
        this.writer   = writer;
        this.maxBytes = maxBytes;
    }

    /**
     * Writes one line, or the closing notice when there is no longer room for one.
     *
     * @param line          the line, in this file's own form, without its terminator
     * @param closingNotice what to say, in that same form, when the bound has been reached; it
     *                      is given the bound in megabytes, which is how the setting is written
     */
    void write(String line, LongFunction<String> closingNotice) {
        if (full) {
            return;
        }
        if (written >= maxBytes) {
            full = true;
            writer.println(closingNotice.apply(maxBytes / (1024L * 1024L)));
            writer.flush();
            return;
        }
        writer.println(line);
        writer.flush();
        written += line.getBytes(StandardCharsets.UTF_8).length
                   + System.lineSeparator().length();
    }

    /** Closes the file. */
    void close() {
        writer.close();
    }
}
