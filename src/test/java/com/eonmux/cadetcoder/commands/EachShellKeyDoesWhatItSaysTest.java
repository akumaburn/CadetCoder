package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ui.Glyphs;

import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.ResizeEvent;
import dev.tamboui.tui.event.TickEvent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Each of the shell's own keys carries out what {@link ShellKeys} says it means, a key that is not
 * one of them edits the line, and every event reaches the part of the shell it is for.
 *
 * <p>The help overlay and what Enter submits are stood in for, so each key is seen to reach them;
 * the line, the console and the transcript are real.</p>
 */
public class EachShellKeyDoesWhatItSaysTest {

    private static final KeyModifiers CTRL = KeyModifiers.of(true, false, false);

    @TempDir
    Path dir;

    private final ShellTranscript  transcript = new ShellTranscript(20, 200);
    private final ShellConsoleView console    =
            new ShellConsoleView(new BackgroundPanes(new WorkerRegistry(), new JobRegistry(ManualTicker.standing())));
    private final ShellRepaint     repaint    = new ShellRepaint();
    private final ShellFlash       flash      = new ShellFlash(repaint);
    private final ShellHelp        help       = mock(ShellHelp.class);
    private final PromptHandshake  prompt     = mock(PromptHandshake.class);
    private final ShellSubmission  submission = mock(ShellSubmission.class);
    private final AtomicInteger    quits      = new AtomicInteger();
    private final AtomicInteger    clears     = new AtomicInteger();
    private final AtomicInteger    interrupts = new AtomicInteger();

    private ShellLineEditor editor;
    private ShellSelection  selection;
    private ShellNavigation navigation;
    private ShellActivity   activity;
    private ShellEvents     events;

    @BeforeEach
    public void wireTheShell() {
        editor     = new ShellLineEditor(new CommandHistory(dir.resolve("history.log")),
                                         () -> Set.of("status"), prompt, repaint);
        selection  = new ShellSelection(
                console, new ShellClipboard(mock(ShellTerminal.class), flash, Glyphs.ASCII),
                repaint);
        navigation = new ShellNavigation(console, selection, flash, repaint);
        activity   = new ShellActivity(
                Glyphs.ASCII, transcript, prompt,
                new ShellActivity.Pending(new RequestMetricsRecorder(ManualTicker.standing()),
                                          new QueuedMessages(request -> { }),
                                          new WorkerRegistry()));
        ShellScrollback scrollback =
                new ShellScrollback(transcript, mock(SessionStore.class), Glyphs.ASCII, repaint);
        ShellKeyboard keyboard = new ShellKeyboard(
                new ShellKeyboard.Wiring(help, console, editor, selection, navigation, submission,
                                         activity, scrollback, prompt, flash, repaint,
                                         Glyphs.ASCII),
                new ShellKeyboard.Requests(interrupts::incrementAndGet, quits::incrementAndGet,
                                           clears::incrementAndGet,
                                           new PermissionModes(new Configuration().getSecurity())::cycle));
        events     = new ShellEvents(new ShellEvents.Wiring(
                keyboard, new ShellMouse(selection, navigation, prompt), help, activity, flash,
                selection, console, submission, repaint));
    }

    private boolean press(KeyEvent key) {
        return events.handle(key);
    }

    private void type(String text) {
        text.chars().forEach(c -> press(KeyEvent.ofChar((char) c)));
    }

    @Test
    public void aCharacterIsTypedIntoTheLine() {
        type("hi");

        assertThat(editor.text()).isEqualTo("hi");
    }

    @Test
    public void f5OpensTheOverviewOfBackgroundWork() {
        assertThat(press(KeyEvent.ofKey(KeyCode.F5))).isTrue();

        assertThat(navigation.showingOverview()).isTrue();
    }

    @Test
    public void f1OpensTheHelp() {
        press(KeyEvent.ofKey(KeyCode.F1));

        verify(help).open();
        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void whileTheHelpIsUpEveryKeyIsTheHelpsAndAPasteGoesNowhere() {
        when(help.isVisible()).thenReturn(true);

        assertThat(press(KeyEvent.ofChar('x'))).isTrue();
        assertThat(events.handle(new dev.tamboui.tui.event.PasteEvent("pasted"))).isFalse();

        verify(help).onKey(any(KeyEvent.class), anyInt());
        assertThat(editor.text()).isEmpty();
    }

    @Test
    public void aPasteGoesIntoTheLine() {
        assertThat(events.handle(new dev.tamboui.tui.event.PasteEvent("pasted"))).isTrue();

        assertThat(editor.text()).isEqualTo("pasted");
    }

    @Test
    public void enterSendsWhatWasTyped() {
        type("  hello ");

        press(KeyEvent.ofKey(KeyCode.ENTER));

        verify(submission).submit("hello");
    }

    @Test
    public void enterOnAnEmptyLineSendsNothing() {
        press(KeyEvent.ofKey(KeyCode.ENTER));

        verify(submission, never()).submit(any());
    }

    @Test
    public void enterAnswersAWaitingQuestionInsteadOfSendingALine() {
        when(prompt.isActive()).thenReturn(true);
        type("yes");

        press(KeyEvent.ofKey(KeyCode.ENTER));

        verify(prompt).submit("yes");
        verify(submission, never()).submit(any());
        assertThat(editor.text()).isEmpty();
    }

    @Test
    public void escapeClearsWhatIsTyped() {
        type("draft");

        press(KeyEvent.ofKey(KeyCode.ESCAPE));

        assertThat(editor.text()).isEmpty();
    }

    @Test
    public void escapeLeavesAFocusedView() {
        navigation.openOverview();

        press(KeyEvent.ofKey(KeyCode.ESCAPE));

        assertThat(console.isFocused()).isFalse();
    }

    @Test
    public void escapeWithAQuestionWaitingWithdrawsIt() {
        when(prompt.isActive()).thenReturn(true);
        type("half an answer");

        press(KeyEvent.ofKey(KeyCode.ESCAPE));

        verify(prompt).cancel();
        assertThat(editor.text()).isEmpty();
    }

    @Test
    public void ctrlCAsksBeforeQuittingAndASecondPressQuits() {
        press(KeyEvent.ofChar('c', CTRL));

        assertThat(quits).hasValue(0);
        assertThat(transcript.snapshot().get(0).lines().get(0)).contains("Press Ctrl+C again");

        press(KeyEvent.ofChar('c', CTRL));

        assertThat(quits).hasValue(1);
    }

    @Test
    public void ctrlCWhileACommandRunsStopsIt() {
        activity.begin("Running status");

        press(KeyEvent.ofChar('c', CTRL));

        assertThat(interrupts).hasValue(1);
    }

    @Test
    public void ctrlLClearsTheConsoleAndCtrlQQuits() {
        press(KeyEvent.ofChar('l', CTRL));
        press(KeyEvent.ofChar('q', CTRL));

        assertThat(clears).hasValue(1);
        assertThat(quits).hasValue(1);
    }

    @Test
    public void f4TogglesSelectMode() {
        press(KeyEvent.ofKey(KeyCode.F4));

        assertThat(selection.isSelectMode()).isTrue();
    }

    @Test
    public void f3ListsWhatWasTyped() {
        editor.remember("/status");

        press(KeyEvent.ofKey(KeyCode.F3));

        assertThat(transcript.snapshot()).anySatisfy(s -> assertThat(s.lines())
                .contains("1: /status"));
    }

    @Test
    public void upRecallsTheLastLineInTheLiveView() {
        editor.remember("/status");

        press(KeyEvent.ofKey(KeyCode.UP));

        assertThat(editor.text()).isEqualTo("/status");
    }

    @Test
    public void upMovesTheOverviewInsteadOfRecallingALine() {
        editor.remember("/status");
        navigation.openOverview();

        press(KeyEvent.ofKey(KeyCode.UP));

        assertThat(editor.text()).isEmpty();
    }

    @Test
    public void aTickRedrawsOnlyWhenSomethingMoved() {
        assertThat(events.handle(TickEvent.of(0, java.time.Duration.ZERO))).isFalse();

        repaint.request();

        assertThat(events.handle(TickEvent.of(1, java.time.Duration.ZERO))).isTrue();
    }

    @Test
    public void aTickStartsTheNextQueuedLine() {
        when(submission.startTheNextQueuedLine()).thenReturn(true);

        assertThat(events.handle(TickEvent.of(0, java.time.Duration.ZERO))).isTrue();
    }

    @Test
    public void aResizeAlwaysRedraws() {
        assertThat(events.handle(new ResizeEvent(80, 24))).isTrue();
    }

    @Test
    public void theWheelScrollsTheHelpWhileItIsUp() {
        when(help.isVisible()).thenReturn(true);
        when(help.onMouse(any(MouseEvent.class), anyInt())).thenReturn(true);

        assertThat(events.handle(MouseEvent.scrollDown(2, 2))).isTrue();

        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void theWheelScrollsTheConsoleOtherwise() {
        assertThat(events.handle(MouseEvent.scrollDown(2, 2))).isTrue();

        verify(help, never()).onMouse(any(MouseEvent.class), anyInt());
    }
}
