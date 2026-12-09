package com.eonmux.cadetcoder.logging;

import java.util.List;

/**
 * How a session log entry reads in the file a person opens.
 *
 * <h2>A table rather than a hundred lines of the same thing</h2>
 *
 * <p>Every kind of entry is written the same way -- a name, a colon, the thing it is about, and
 * then whatever else was recorded alongside it, each as {@code | Name: value}. Written out as a
 * branch per kind, that was a hundred lines in which each branch differed from its neighbours by a
 * word, so a kind added later got a branch copied from whichever one was nearest and the differences
 * between them stopped meaning anything.</p>
 *
 * <p>Said once and applied to a table, adding a kind is a row. The table is the
 * {@link LogEntryType} constants themselves, each of which must name its {@link Shape}, so a kind
 * added without a row does not fall through to a default rendering that nobody looked at -- it
 * fails to compile.</p>
 */
final class SessionLogLine {

    /** How much of a long line is shown before the middle is replaced by a count of what is not. */
    private static final int SHOWN_EITHER_END = 100;

    private SessionLogLine() {
    }

    /** What follows the colon. */
    enum Head { MESSAGE, SHORTENED_MESSAGE, SOURCE }

    /**
     * One thing recorded alongside an entry, and how it is shown.
     *
     * @param key  the name it was recorded under
     * @param name the name it is shown under
     * @param unit what it is measured in, appended to the value; empty if it is not a measurement
     */
    record Detail(String key, String name, String unit) {
        Detail(String key, String name) {
            this(key, name, "");
        }
    }

    /**
     * How one kind of entry is written.
     *
     * @param label   the name the line starts with
     * @param head    what follows the colon
     * @param details what else is shown, in order, when it was recorded
     */
    record Shape(String label, Head head, List<Detail> details) {
        Shape(String label, Head head, Detail... details) {
            this(label, head, List.of(details));
        }
    }

    /**
     * Renders an entry as the one line it occupies in the readable log.
     *
     * @param entry what to write down
     * @return the line, without its timestamp, which the writer puts in front of it
     */
    static String from(SessionLogEntry entry) {
        Shape         shape = entry.type().readableShape();
        StringBuilder line  = new StringBuilder(shape.label()).append(": ")
                                                              .append(head(entry, shape.head()));
        for (Detail detail : shape.details()) {
            if (entry.metadata().containsKey(detail.key())) {
                line.append(" | ").append(detail.name()).append(": ")
                    .append(entry.metadata().get(detail.key())).append(detail.unit());
            }
        }
        appendFailure(line, entry);
        return line.toString();
    }

    private static String head(SessionLogEntry entry, Head head) {
        return switch (head) {
            case MESSAGE           -> entry.message();
            case SHORTENED_MESSAGE -> shortened(entry.message());
            case SOURCE            -> entry.source();
        };
    }

    /**
     * Adds the failure an entry carries, whatever kind of entry it is.
     *
     * <p>Only errors carry one today. Tying it to the kind would be fragile: an exception attached
     * to any other kind would be written to the JSON record and left out of the readable line, so
     * the two files would disagree about the same event.</p>
     */
    private static void appendFailure(StringBuilder line, SessionLogEntry entry) {
        SessionLogEntry.LoggedFailure failure = entry.failure();
        if (failure != null) {
            line.append(" | Exception: ").append(failure.type()).append(": ")
                .append(failure.message());
        }
    }

    /**
     * A long line with its middle replaced by a count of what was left out.
     *
     * <p>Both ends rather than the first part alone: command output is read for how it started and
     * for how it ended, and the end is the half that says what went wrong.</p>
     */
    private static String shortened(String text) {
        if (text == null) {
            return "null";
        }
        if (text.length() <= SHOWN_EITHER_END * 2) {
            return text;
        }
        return text.substring(0, SHOWN_EITHER_END)
               + " ... [" + (text.length() - SHOWN_EITHER_END * 2) + " chars] ... "
               + text.substring(text.length() - SHOWN_EITHER_END);
    }
}
