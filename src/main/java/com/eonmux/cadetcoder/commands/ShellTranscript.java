package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.TranscriptEntry;
import com.eonmux.cadetcoder.ui.CollapsedOutput;
import com.eonmux.cadetcoder.ui.OutputLineStyler;
import com.eonmux.cadetcoder.ui.ProgramOutput;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * An ordered, thread-safe transcript of interactive-shell output, split into discrete
 * <em>segments</em>. Each command the user runs becomes one top-level segment; while a command is
 * producing output, any sub-header line it prints (classified as {@link OutputLineStyler.Kind#SUBHEADER};
 * note {@link OutputLineStyler.Kind#ITERATION} looks the same but deliberately does not open one,
 * e.g. an AI agent's {@code -- Step 2 of 5 --}) automatically opens a nested <em>section</em>
 * segment. This is what lets the TUI scroll an individual result in isolation and tab between an
 * agent's sub-steps.
 *
 * <p>Output text may arrive in arbitrary chunks (with or without trailing newlines); the transcript
 * buffers a trailing partial line and only commits — and classifies — complete lines, mirroring the
 * semantics of {@link ShellOutputBuffer}, which each segment uses for its own bounded line store.</p>
 *
 * <p>All public methods are {@code synchronized}; {@link #snapshot()} returns an immutable,
 * point-in-time copy safe to read from the render thread while command threads append.</p>
 */
public final class ShellTranscript {

    /** The role of a segment, used for styling and navigation. */
    public enum Kind {
        /** Shell-generated content (welcome banner, notices, history dumps). */
        SYSTEM,
        /** One user command and its captured output. */
        COMMAND,
        /** A sub-section opened by a sub-header within a command (e.g. an agent step). */
        SECTION;

        /** The kind a saved region names, or {@link #SYSTEM} for one this version does not know. */
        static Kind named(String name) {
            for (Kind k : values()) {
                if (k.name().equals(name)) {
                    return k;
                }
            }
            return SYSTEM;
        }
    }

    /** Completion state of a segment, surfaced as a status marker in focus mode. */
    public enum Status {
        NONE, RUNNING, OK, ERROR;

        /** The status a saved region names, or {@link #NONE} for one this version does not know. */
        static Status named(String name) {
            for (Status v : values()) {
                if (v.name().equals(name)) {
                    return v;
                }
            }
            return NONE;
        }
    }

    /** Whether a segment is carried into the saved session, or shown and then not carried across. */
    private enum Keeping { SAVED, EPHEMERAL }

    private final int maxSegments;
    private final int perSegmentLines;

    private final List<Segment> segments = new ArrayList<>();
    private Segment activeTop;   // current top-level (COMMAND/SYSTEM) segment
    private Segment activeSink;  // where committed lines are routed (a section, or the top segment)

    /**
     * Whether the lines arriving now are a command's hidden output.
     *
     * <p>Held here rather than read back off the buffer because a run can be long and the answer is
     * needed for every line. Cleared whenever a new top-level segment opens: a run whose closing
     * marker never arrived must not swallow the sections of the command after it.</p>
     */
    private boolean insideHiddenOutput;

    /**
     * Whether the lines arriving now are what a program printed.
     *
     * <p>Held and cleared like {@link #insideHiddenOutput}, and for the same reason.</p>
     */
    private boolean insideProgramOutput;
    private String  pending = "";
    private int     nextId  = 0;

    /**
     * The id of the oldest segment the console shows; every older one was cleared from view.
     *
     * <p>A mark rather than a removal, because the console is not the only reader. The scrollback
     * saved with the session is read from here too, and a resumed session replays it: removing the
     * segments to clear the screen also removed everything before the clear from the saved
     * session. {@link #persistable} ignores the mark.</p>
     */
    private int shownFrom = 0;

    public ShellTranscript(int maxSegments, int perSegmentLines) {
        this.maxSegments     = Math.max(1, maxSegments);
        this.perSegmentLines = Math.max(1, perSegmentLines);
    }

    /**
     * Begin a new top-level segment, making it the active sink for subsequent output.
     *
     * @return the created segment (its mutable {@link Segment} handle, e.g. to set status later)
     */
    public synchronized Segment beginSegment(Kind kind, String title) {
        return beginSegment(kind, title, Keeping.SAVED);
    }

    /**
     * Begin a segment the shell writes afresh every time it starts.
     *
     * <p>The welcome banner and the "session resumes here" marker are printed on every start and
     * were also saved with the scrollback, so each restore stacked another copy on the ones already
     * there: after three resumes the top of the transcript was three welcome banners deep. They are
     * not a record of anything that happened — they are the shell introducing itself — so they are
     * shown and then not carried across.</p>
     *
     * @return the created segment
     */
    public synchronized Segment beginEphemeralSegment(Kind kind, String title) {
        return beginSegment(kind, title, Keeping.EPHEMERAL);
    }

    private synchronized Segment beginSegment(Kind kind, String title, Keeping keeping) {
        flushPendingToSink();
        insideHiddenOutput = false;
        insideProgramOutput = false;
        Segment s = new Segment(nextId++, kind, 0, title == null ? "" : title, perSegmentLines,
                                keeping);
        segments.add(s);
        activeTop  = s;
        activeSink = s;
        trim();
        return s;
    }

    /**
     * Where lines are being filed right now: the top-level region and the sink inside it.
     *
     * <p>Both, because they are not always the same segment -- a command with sub-sections open
     * routes to the newest section while the command remains the region -- and putting only one of
     * them back would leave the transcript describing a shape it is not in.</p>
     *
     * @param top  the top-level segment, or {@code null} if nothing is open
     * @param sink the segment lines are appended to, or {@code null}
     */
    public record Where(Segment top, Segment sink) { }

    /**
     * Where lines are being filed right now, so a caller can put it back afterwards.
     *
     * @return the current routing
     */
    public synchronized Where activeWhere() {
        return new Where(activeTop, activeSink);
    }

    /**
     * Routes lines where they were going before, after something wrote elsewhere in between.
     *
     * <p>{@link #beginSegment} is one-way: it makes the new segment the sink and there was no way
     * back. Anything the shell prints of its own accord WHILE a command is running -- the history
     * dump F3 produces is the one that does -- therefore captured the rest of that command's output
     * permanently.</p>
     *
     * @param where what {@link #activeWhere()} returned; segments no longer retained, or cleared
     *              from view, are ignored
     */
    public synchronized void resumeWhere(Where where) {
        if (where == null || where.sink() == null || !segments.contains(where.sink())
            || where.sink().id() < shownFrom) {
            // Also a segment cleared from view: output sent back there would never be seen.
            return;
        }
        flushPendingToSink();
        activeSink = where.sink();
        activeTop  = segments.contains(where.top()) ? where.top() : where.sink();
    }

    /** Append raw text (possibly multi-line and/or partial) to the active segment. */
    public synchronized void append(String text) {
        if (text == null) {
            return;
        }
        String combined = pending + text;
        pending = "";
        int start = 0;
        for (int i = 0; i < combined.length(); i++) {
            if (combined.charAt(i) == '\n') {
                routeCompleteLine(combined.substring(start, i));
                start = i + 1;
            }
        }
        pending = combined.substring(start);
    }

    /** Append a single complete line. */
    public synchronized void appendLine(String line) {
        flushPendingToSink();
        routeCompleteLine(line == null ? "" : line);
    }

    /** Remove every segment and reset, keeping the monotonic id counter. */
    public synchronized void clear() {
        segments.clear();
        activeTop  = null;
        activeSink = null;
        pending    = "";
    }

    /**
     * Hides everything so far from the console, and keeps it for the saved session.
     *
     * <p>A partial line is committed first, into the segment it belongs to, so it is kept rather
     * than carried into whatever is printed next. Output after this opens a region of its own.</p>
     */
    public synchronized void clearView() {
        flushPendingToSink();
        shownFrom  = nextId;
        activeTop  = null;
        activeSink = null;
    }

    /** Number of segments the console shows. */
    public synchronized int segmentCount() {
        return shown().size();
    }

    /** Ordered ids of the segments the console shows (cheap; for focus navigation). */
    public synchronized List<Integer> segmentIds() {
        List<Integer> ids = new ArrayList<>();
        for (Segment s : shown()) {
            ids.add(s.id());
        }
        return ids;
    }

    /** The segments not cleared from view, oldest first. */
    private List<Segment> shown() {
        List<Segment> out = new ArrayList<>(segments.size());
        for (Segment s : segments) {
            if (s.id() >= shownFrom) {
                out.add(s);
            }
        }
        return out;
    }

    /** Title of the segment with the given id, or {@code ""} if it is no longer retained. */
    public synchronized String titleOf(int id) {
        for (Segment s : segments) {
            if (s.id() == id) {
                return s.title();
            }
        }
        return "";
    }

    /**
     * Title of the section currently receiving output within {@code owner}, or {@code ""}.
     *
     * <p>This is "what is happening right now": every sub-header a command prints opens a section
     * titled with that text, and output keeps landing there until the next sub-header arrives. The
     * commands already publish their activity in the right order relative to the work, so nothing
     * new has to be threaded through them.</p>
     *
     * <p>Scoped to {@code owner} deliberately. Output capture is global, so an interrupted or nested
     * command could otherwise leave its last section as the answer and paint a stale activity over
     * whatever is running now.</p>
     *
     * @param owner the segment the caller believes is running
     * @return the active section's title, or {@code ""} when {@code owner} is not the active segment
     *         or has not opened a section
     */
    public synchronized String activeSectionTitleFor(Segment owner) {
        if (owner == null || activeTop != owner || activeSink == null || activeSink == activeTop) {
            return "";
        }
        return activeSink.title();
    }

    /** Committed line count across the segments shown (excludes the uncommitted partial). */
    public synchronized int totalLines() {
        int n = 0;
        for (Segment s : shown()) {
            n += s.lineCount();
        }
        return n;
    }

    /**
     * Immutable, point-in-time view of what the console shows. The active segment's uncommitted
     * partial line (if any) is included as its trailing line so streaming output is visible.
     */
    public synchronized List<Snapshot> snapshot() {
        List<Snapshot> out = new ArrayList<>(segments.size());
        for (Segment s : shown()) {
            out.add(s.snapshot(s == activeSink ? pending : ""));
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * The most recent part of the scrollback, in a form that can be saved.
     *
     * <p>Bounded from the END, because recency is what a restored session is for and because the
     * unbounded form is far too large to write on every turn: this store holds up to
     * {@code maxSegments} regions of {@code perSegmentLines} lines each, and a session is saved
     * after every exchange. Walking backwards and stopping at a line budget keeps the cost
     * proportional to what is kept rather than to what is held.</p>
     *
     * <p>Regions the shell reprints at every start are left out; see
     * {@link #beginEphemeralSegment(Kind, String)}.</p>
     *
     * @param maxSegments how many regions to keep at most, newest first
     * @param maxLines    the total line budget across those regions
     * @return the regions to persist, oldest first
     */
    public synchronized List<TranscriptEntry> persistable(int maxSegments, int maxLines) {
        List<TranscriptEntry> kept = new ArrayList<>();
        int lineBudget = Math.max(0, maxLines);
        for (int i = segments.size() - 1; i >= 0 && kept.size() < maxSegments && lineBudget > 0; i--) {
            Segment s = segments.get(i);
            if (s.isEphemeral()) {
                continue; // reprinted on every start; see beginEphemeralSegment
            }
            List<String> lines = s.tail(lineBudget);
            lineBudget -= lines.size();
            kept.add(s.entry(lines));
        }
        Collections.reverse(kept);
        return kept;
    }

    /**
     * Replaces the scrollback with a saved one.
     *
     * <p>Unknown kinds and statuses fall back to neutral values rather than failing the restore: a
     * session file outlives the code that wrote it, and losing a whole conversation because one
     * segment names a role this version dropped would be the wrong trade.</p>
     *
     * @param entries the saved regions, oldest first; {@code null} or empty clears nothing
     */
    public synchronized void restore(List<TranscriptEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        for (TranscriptEntry entry : entries) {
            Segment s = Segment.restored(nextId++, entry, perSegmentLines);
            segments.add(s);
            // A section belongs UNDER a command, so restoring one must not make it the top segment:
            // routeCompleteLine only opens a new section while the top is a COMMAND, so a restored
            // session whose newest region happened to be a section could not open another one, and
            // the rest of that session's sub-headers landed as ordinary body text.
            if (s.kind() != Kind.SECTION || activeTop == null) {
                activeTop = s;
            }
            activeSink = s;
        }
        trim();
    }

    // ------------------------------------------------------------------
    // internals
    // ------------------------------------------------------------------

    /**
     * Files one committed line, opening a section for a sub-header that is not inside hidden output.
     *
     * <h2>Why the collapsed run is excluded</h2>
     *
     * <p>A collapsed run is one command's output, marked so the live console can leave it out and a
     * focused result can show it. The text inside it is whatever the command printed, and a command
     * prints sub-headers of its own: {@code multiread} heads every file it read with one. Each of
     * those opened a section, which took the rest of the output out of the segment that holds the
     * opening marker -- so the body went on screen in full while the marker sat in the segment
     * behind it with nothing left to hide. Hidden output belongs to the result that produced it,
     * whatever shape the text is.</p>
     *
     * <p>Program output still opens sections, because a step's output holds the tool's own
     * sub-headers. The run of program output then goes on in the new section, so that section
     * begins with an opening marker of its own.</p>
     */
    private void routeCompleteLine(String line) {
        ensureActive();
        noteRunMarkers(line);
        if (!insideHiddenOutput && activeTop.kind() == Kind.COMMAND
                && OutputLineStyler.classify(line) == OutputLineStyler.Kind.SUBHEADER) {
            openSection(line);
        }
        activeSink.appendLine(line);
    }

    /** Keeps track of whether the lines arriving are inside hidden output, or a program's. */
    private void noteRunMarkers(String line) {
        if (CollapsedOutput.opens(line)) {
            insideHiddenOutput = true;
        } else if (CollapsedOutput.closes(line)) {
            insideHiddenOutput = false;
        } else if (ProgramOutput.opens(line)) {
            insideProgramOutput = true;
        } else if (ProgramOutput.closes(line)) {
            insideProgramOutput = false;
        }
    }

    /** Opens a section titled by the sub-header that opened it, and routes lines into it. */
    private void openSection(String subheader) {
        Segment section = new Segment(nextId++, Kind.SECTION, 1, cleanSubheader(subheader),
                                      perSegmentLines, Keeping.SAVED);
        segments.add(section);
        activeSink = section;
        trim();
        if (insideProgramOutput) {
            section.appendLine(ProgramOutput.OPEN);
        }
    }

    private void ensureActive() {
        if (activeTop == null) {
            Segment s = new Segment(nextId++, Kind.SYSTEM, 0, "", perSegmentLines, Keeping.SAVED);
            segments.add(s);
            activeTop  = s;
            activeSink = s;
            trim();
        }
    }

    /** Commit any buffered partial line as a real line in its sink (used before a hard boundary). */
    private void flushPendingToSink() {
        if (!pending.isEmpty()) {
            ensureActive();
            activeSink.appendLine(pending);
            pending = "";
        }
    }

    private void trim() {
        // Never drop the active segment; only retire old, completed ones.
        while (segments.size() > maxSegments) {
            Segment oldest = segments.get(0);
            if (oldest == activeTop || oldest == activeSink) {
                break;
            }
            segments.remove(0);
        }
    }

    /**
     * Derives a section title from the sub-header line that opened it, by stripping the marker.
     *
     * <p>Both marker vocabularies are handled, matching {@link OutputLineStyler#classify}: the
     * single-glyph Unicode form ({@code ▸ Thinking}) and the bracketed ASCII fallback
     * ({@code -- Thinking --}). Leaving a delimiter in the title would carry it into the focus-mode
     * console title and the status bar, which both render this string verbatim.</p>
     */
    private static String cleanSubheader(String line) {
        String t = line.strip();
        if (t.startsWith(OutputLineStyler.SUBHEADER_GLYPH)) {
            t = t.substring(OutputLineStyler.SUBHEADER_GLYPH.length()).strip();
        } else if (t.startsWith(OutputLineStyler.ITERATION_GLYPH)) {
            t = t.substring(OutputLineStyler.ITERATION_GLYPH.length()).strip();
        } else if (t.startsWith(OutputLineStyler.ITERATION_GLYPH_ASCII)) {
            t = t.substring(OutputLineStyler.ITERATION_GLYPH_ASCII.length()).strip();
        } else if (t.startsWith("--") && t.endsWith("--") && t.length() >= 4) {
            t = t.substring(2, t.length() - 2).strip();
        }
        return t.isEmpty() ? "section" : t;
    }

    /** Mutable per-segment store. Exposed only as an opaque handle for status updates. */
    public static final class Segment {
        private final int               id;
        private final Kind              kind;
        private final int               depth;
        private final String            title;
        private final ShellOutputBuffer buffer;
        private final Keeping           keeping;
        private volatile Status         status = Status.NONE;

        private Segment(int id, Kind kind, int depth, String title, int maxLines, Keeping keeping) {
            this.id      = id;
            this.kind    = kind;
            this.depth   = depth;
            this.title   = title;
            this.buffer  = new ShellOutputBuffer(maxLines);
            this.keeping = keeping;
        }

        /** A segment rebuilt from a saved region, with its lines and status. */
        private static Segment restored(int id, TranscriptEntry entry, int maxLines) {
            Segment s = new Segment(id, Kind.named(entry.getKind()), Math.max(0, entry.getDepth()),
                                    entry.getTitle() == null ? "" : entry.getTitle(), maxLines,
                                    Keeping.SAVED);
            s.status = Status.named(entry.getStatus());
            for (String line : entry.getLines()) {
                s.appendLine(line == null ? "" : line);
            }
            return s;
        }

        public int id() {
            return id;
        }

        public void setStatus(Status status) {
            this.status = status == null ? Status.NONE : status;
        }

        public Status status() {
            return status;
        }

        private Kind kind() {
            return kind;
        }

        private String title() {
            return title;
        }

        private boolean isEphemeral() {
            return keeping == Keeping.EPHEMERAL;
        }

        private int lineCount() {
            return buffer.size();
        }

        private void appendLine(String line) {
            buffer.appendLine(line);
        }

        /**
         * The newest of this segment's lines, up to a budget.
         *
         * <p>A region larger than what is left keeps its TAIL: the end of a command's output is the
         * part that says how it went.</p>
         */
        private List<String> tail(int budget) {
            List<String> lines = buffer.snapshot();
            if (lines.size() > budget) {
                return new ArrayList<>(lines.subList(lines.size() - budget, lines.size()));
            }
            return lines;
        }

        /** This segment as it is saved, holding the lines given. */
        private TranscriptEntry entry(List<String> lines) {
            TranscriptEntry.Region region =
                    new TranscriptEntry.Region(kind.name(), depth, title, status.name());
            return TranscriptEntry.of(region, lines);
        }

        /** This segment as the console draws it, with a partial line still arriving, if any. */
        private Snapshot snapshot(String partial) {
            List<String> lines = buffer.snapshot();
            if (!partial.isEmpty()) {
                lines = new ArrayList<>(lines);
                lines.add(partial);
            }
            return new Snapshot(id, kind, depth, title, status, Collections.unmodifiableList(lines));
        }
    }

    /**
     * Immutable render-time view of a single segment.
     *
     * @param id     the segment's id, stable for the life of the transcript
     * @param kind   what the segment holds
     * @param depth  0 for a top-level segment, 1 for a section inside one
     * @param title  the segment's heading
     * @param status how the command it belongs to went
     * @param lines  its lines, the partial one still arriving included
     */
    public record Snapshot(int id, Kind kind, int depth, String title, Status status,
                           List<String> lines) {
    }
}
