package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.session.TranscriptEntry;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.Glyphs;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What the shell writes into the transcript on its own behalf: lines, notices, the heading of each
 * command, the history listing, the banner, and a resumed session's scrollback.
 */
public class TheShellWritesItsOwnLinesTest {

    private final ShellTranscript transcript = new ShellTranscript(20, 200);
    private final SessionStore  sessions   = mock(SessionStore.class);
    private final ShellRepaint    repaint    = new ShellRepaint();
    private final ShellScrollback scrollback =
            new ShellScrollback(transcript, sessions, Glyphs.ASCII, repaint);

    private ShellTranscript.Snapshot last() {
        List<ShellTranscript.Snapshot> shown = transcript.snapshot();
        return shown.get(shown.size() - 1);
    }

    @Test
    public void aLineIsWrittenWithoutItsTerminalEscapesAndAsksForARedraw() {
        transcript.beginSegment(ShellTranscript.Kind.SYSTEM, "Notes");

        scrollback.append("\u001B[31mred\u001B[0m\n");

        assertThat(last().lines()).containsExactly("red");
        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void aNoticeIsSetApartFromWhatCommandsPrint() {
        transcript.beginSegment(ShellTranscript.Kind.SYSTEM, "Notes");

        scrollback.notice("Queued: status");

        assertThat(last().lines()).containsExactly("*** Queued: status ***");
    }

    @Test
    public void aCommandOpensARunningRegionHeadedByWhatWasTyped() {
        ShellTranscript.Segment opened = scrollback.openCommand("status --all");

        ShellTranscript.Snapshot shown = last();
        assertThat(shown.id()).isEqualTo(opened.id());
        assertThat(shown.kind()).isEqualTo(ShellTranscript.Kind.COMMAND);
        assertThat(shown.status()).isEqualTo(ShellTranscript.Status.RUNNING);
        assertThat(shown.lines()).containsExactly("> status --all");
    }

    @Test
    public void theHistoryListingLeavesTheRunningCommandWritingWhereItWas() {
        ShellTranscript.Segment running = scrollback.openCommand("chat");

        scrollback.history(List.of("1: chat"));
        scrollback.line("the answer");

        ShellTranscript.Snapshot command = transcript.snapshot().stream()
                .filter(s -> s.id() == running.id()).findFirst().orElseThrow();
        assertThat(command.lines()).containsExactly("> chat", "the answer");
        assertThat(transcript.snapshot()).anySatisfy(s -> {
            assertThat(s.title()).isEqualTo("Command History");
            assertThat(s.lines()).contains("1: chat");
        });
    }

    @Test
    public void theBannerIsShownButNeverSaved() {
        when(sessions.getCurrentSessionId()).thenReturn("abc123");

        scrollback.welcome("v9", TestServices.create().services().safeguards());

        assertThat(String.join("\n", last().lines())).contains("abc123");
        assertThat(transcript.persistable(ShellScrollback.PERSISTED_SEGMENTS,
                                          ShellScrollback.PERSISTED_LINES)).isEmpty();
    }

    @Test
    public void aFreshSessionReplaysNothing() {
        when(sessions.isResumed()).thenReturn(false);

        scrollback.replayRestored();

        assertThat(transcript.snapshot()).isEmpty();
    }

    @Test
    public void aResumedSessionPutsItsScrollbackBackAndSaysWhereItResumes() {
        ShellTranscript earlier = new ShellTranscript(20, 200);
        earlier.beginSegment(ShellTranscript.Kind.COMMAND, "status");
        earlier.appendLine("> status");
        earlier.appendLine("all clean");
        List<TranscriptEntry> saved = earlier.persistable(10, 100);
        when(sessions.isResumed()).thenReturn(true);
        when(sessions.getTranscript()).thenReturn(saved);

        scrollback.replayRestored();

        assertThat(transcript.snapshot().get(0).lines()).containsExactly("> status", "all clean");
        assertThat(last().lines()).containsExactly("Session resumes here.", "");
    }

    @Test
    public void aResumedSessionWithNoScrollbackAndNoConversationShowsNothing() {
        when(sessions.isResumed()).thenReturn(true);
        when(sessions.getTranscript()).thenReturn(List.of());
        when(sessions.getConversationHistory()).thenReturn(List.of());

        scrollback.replayRestored();

        assertThat(transcript.snapshot()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    public void aSaveReadsTheScrollbackFromHere() {
        scrollback.offerForSaving();
        ArgumentCaptor<Supplier<List<TranscriptEntry>>> source =
                ArgumentCaptor.forClass(Supplier.class);
        verify(sessions).setTranscriptSource(source.capture());
        scrollback.openCommand("status");

        assertThat(source.getValue().get()).hasSize(1);
    }

    @Test
    public void clearingTheViewKeepsWhatIsSavedAndClearingAllDoesNot() {
        scrollback.openCommand("status");

        scrollback.clearView();

        assertThat(transcript.snapshot()).isEmpty();
        assertThat(transcript.persistable(10, 100)).hasSize(1);

        scrollback.clearAll();

        assertThat(transcript.persistable(10, 100)).isEmpty();
    }

    @Test
    public void notesAfterASessionSwitchGoInARegionOfTheirOwn() {
        ShellTranscript.Segment notes = scrollback.openSessionNotes();
        scrollback.line("Started a new session.");

        assertThat(last().id()).isEqualTo(notes.id());
        assertThat(last().title()).isEqualTo("Session");
    }
}
