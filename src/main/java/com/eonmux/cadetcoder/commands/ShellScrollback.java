package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.session.TranscriptEntry;
import com.eonmux.cadetcoder.ui.AnsiStripper;
import com.eonmux.cadetcoder.ui.Glyphs;

import java.util.List;

/**
 * What the shell itself writes into the transcript: its own lines and notices, the banner, a
 * resumed session's conversation, and the history listing.
 *
 * <p>Everything a command prints arrives through the shell's output routing and is appended as it
 * comes; what is here is the shell speaking for itself. Both go through {@link #append}, so both are
 * cleaned of terminal escapes the same way and both ask for the same redraw.</p>
 *
 * <p>Thread-safe: the transcript it writes into is, and a command thread prints notices through
 * here as the render thread does.</p>
 */
final class ShellScrollback {

    /**
     * How much scrollback is carried across a restart.
     *
     * <p>Far smaller than what is held live. The session file is rewritten after every exchange, so
     * what goes in it is bounded by what is worth writing that often, not by what the shell can
     * display -- and the newest regions are the ones a reopened session is for.</p>
     */
    static final int PERSISTED_SEGMENTS = 40;
    static final int PERSISTED_LINES    = 2_000;

    private final ShellTranscript transcript;
    private final SessionStore  sessions;
    private final Glyphs          glyphs;
    private final ShellRepaint    repaint;

    /**
     * @param transcript where the lines go
     * @param sessions   the session being shown, for the banner and a resumed conversation
     * @param glyphs     the marks this terminal can draw
     * @param repaint    asked for a redraw whenever a line is written
     */
    ShellScrollback(ShellTranscript transcript, SessionStore sessions, Glyphs glyphs,
                    ShellRepaint repaint) {
        this.transcript = transcript;
        this.sessions   = sessions;
        this.glyphs     = glyphs;
        this.repaint    = repaint;
    }

    /**
     * Appends text as it arrived, possibly several lines or part of one.
     *
     * <p>New output does NOT drag the view back to the bottom. A reader already following is kept
     * there by the draw itself, so this could only ever act on a reader who had deliberately
     * scrolled back -- and it did: paging up while a command was printing snapped the view to the
     * tail on the next chunk, which made scrolling back impossible for as long as anything was
     * running. Ctrl+End follows again, which is what the status bar has always offered.</p>
     *
     * @param text the text; terminal escapes are stripped, since the console draws its own colours
     */
    void append(String text) {
        transcript.append(AnsiStripper.strip(text));
        repaint.request();
    }

    /**
     * Appends one whole line.
     *
     * @param text the line, without its terminator
     */
    void line(String text) {
        append(text + "\n");
    }

    /**
     * Appends a notice from the shell itself ({@code *** ... ***}, styled dim).
     *
     * @param message what to say
     */
    void notice(String message) {
        line("*** " + message + " ***");
    }

    /**
     * Opens the region a command's output goes into, headed by the line as it is shown.
     *
     * @param recorded the line as typed, secrets masked
     * @return the region, marked as running
     */
    ShellTranscript.Segment openCommand(String recorded) {
        ShellTranscript.Segment opened = transcript.beginSegment(ShellTranscript.Kind.COMMAND,
                                                                 recorded);
        opened.setStatus(ShellTranscript.Status.RUNNING);
        line("> " + recorded);
        return opened;
    }

    /**
     * Opens a region for what a command says after switching sessions.
     *
     * <p>The command that switched has more to say -- which session was started, and how to get back
     * to the one being left. Opening a region for it keeps that out of the banner, which is
     * reprinted at every start and therefore never saved.</p>
     *
     * @return the region
     */
    ShellTranscript.Segment openSessionNotes() {
        return transcript.beginSegment(ShellTranscript.Kind.SYSTEM, "Session");
    }

    /**
     * The opening banner, in a region that is not saved: the shell prints it at every start, so
     * carrying it in the saved scrollback would stack another copy on the ones already there at
     * every resume.
     *
     * @param version    what this build calls itself
     * @param safeguards the security settings and permission mode the banner describes
     */
    void welcome(String version, Safeguards safeguards) {
        String sessionId = sessions.getCurrentSessionId();
        transcript.beginEphemeralSegment(ShellTranscript.Kind.SYSTEM, "Welcome");
        ShellWelcome.Opening opening = new ShellWelcome.Opening(
                version, System.getProperty("user.dir"),
                sessionId == null ? "new session" : sessionId);
        for (String text : ShellWelcome.banner(opening, glyphs,
                                               safeguards.settings(),
                                               safeguards.modes().current())) {
            line(text);
        }
    }

    /**
     * Puts a resumed session's conversation back on screen.
     *
     * <p>{@code --continue} restored the conversation into the MODEL's context and nowhere else, so
     * the shell opened on an empty transcript: the model knew what had been discussed and the person
     * it was talking to had nothing to scroll back through. Everything needed was already loaded and
     * simply never shown.</p>
     *
     * <p>The saved scrollback is the faithful form: raw lines, restored into real segments, so it
     * renders at this terminal's width in the theme in force now and reads exactly like the session
     * that was closed -- commands, their output and all.</p>
     */
    void replayRestored() {
        if (!sessions.isResumed()) {
            return;
        }
        List<TranscriptEntry> saved = sessions.getTranscript();
        if (!saved.isEmpty()) {
            transcript.restore(saved);
            transcript.beginEphemeralSegment(ShellTranscript.Kind.SYSTEM, "Resumed");
            line("Session resumes here.");
            line("");
            return;
        }
        replayConversation();
    }

    /**
     * Replays a resumed conversation that has no saved scrollback: a session from before
     * transcripts were kept, or one that only ever ran outside the shell. The conversation is still
     * there, so it is shown rather than nothing.
     *
     * <p>Replayed under its own heading, and bounded. A restored history runs to whatever share of
     * the context window the resume budget allows, and pouring all of it into the scrollback would
     * push the banner -- the part saying which session this even is -- out of reach on the way
     * in.</p>
     */
    private void replayConversation() {
        List<String> lines = ShellWelcome.resumedConversation(
                sessions.getConversationHistory(), ShellWelcome.REPLAYED_TURNS, glyphs);
        if (lines.isEmpty()) {
            return;
        }
        transcript.beginSegment(ShellTranscript.Kind.SYSTEM, "Resumed conversation");
        for (String text : lines) {
            line(text);
        }
    }

    /** Lets the session's save read the scrollback from here; see SessionStore#setTranscriptSource. */
    void offerForSaving() {
        sessions.setTranscriptSource(
                () -> transcript.persistable(PERSISTED_SEGMENTS, PERSISTED_LINES));
    }

    /**
     * Prints the recent command lines into a region of their own.
     *
     * <p>The region it opens becomes the transcript's active sink, so whatever was printing when the
     * key was pressed is filed under it from that moment on. F3 can be pressed at any time,
     * including mid-run, so the previous sink is put back before this returns: without that, the
     * tail of a running command's answer landed under a "Command History" heading, rendered as
     * system chrome rather than as the model's prose, opened no further sub-sections, froze the
     * header's activity line, and left the run's OK mark stamped on a region that had stopped
     * mid-stream. Every press added another such region, each one saved into the session file and
     * replayed on resume.</p>
     *
     * @param recent the lines to list, already numbered
     */
    void history(List<String> recent) {
        ShellTranscript.Where previous = transcript.activeWhere();
        transcript.beginSegment(ShellTranscript.Kind.SYSTEM, "Command History");
        line(glyphs.subheaderMarker() + " Command History" + glyphs.subheaderCloser());
        for (String entry : recent) {
            line(entry);
        }
        transcript.resumeWhere(previous);
    }

    /**
     * Clears the console, for {@code /clear} and Ctrl+L.
     *
     * <p>Only the view: the regions are kept for the scrollback saved with the session, and the
     * session log is never touched by the console at all. See {@link ShellTranscript#clearView()}.</p>
     */
    void clearView() {
        transcript.clearView();
    }

    /** Empties the transcript altogether, for a console that is about to show another session. */
    void clearAll() {
        transcript.clear();
    }
}
