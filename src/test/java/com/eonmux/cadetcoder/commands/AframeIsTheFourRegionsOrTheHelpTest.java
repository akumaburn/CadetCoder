package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.Glyphs;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A frame is the header, the console, the status bar and the input line stacked top to bottom --
 * or, while the help overlay is up, the overlay alone.
 */
public class AframeIsTheFourRegionsOrTheHelpTest {

    private static final int WIDTH  = 80;
    private static final int HEIGHT = 20;

    @TempDir
    Path dir;

    private final ShellTranscript  transcript = new ShellTranscript(20, 200);
    private final ShellConsoleView console    =
            new ShellConsoleView(new BackgroundPanes(new WorkerRegistry(), new JobRegistry(ManualTicker.standing())));
    private final ShellRepaint     repaint    = new ShellRepaint();
    private final ShellFlash       flash      = new ShellFlash(repaint);
    private final PromptHandshake  prompt     = new PromptHandshake();
    private final ShellHelp        help       = mock(ShellHelp.class);

    private ShellScreen screen() {
        ShellLineEditor editor = new ShellLineEditor(
                new CommandHistory(dir.resolve("history.log")), () -> Set.of("status"), prompt,
                repaint);
        ShellSelection selection = new ShellSelection(
                console, new ShellClipboard(mock(ShellTerminal.class), flash, Glyphs.ASCII),
                repaint);
        ShellSettings settings = TestServices.create(dir.resolve(".cadet")).shell();
        ShellActivity activity = new ShellActivity(
                Glyphs.ASCII, transcript, prompt,
                new ShellActivity.Pending(settings.metrics(), new QueuedMessages(request -> { }),
                                          new WorkerRegistry()));
        return new ShellScreen(
                new ShellScreen.Sources(transcript, console, selection, activity, editor,
                                        flash, prompt),
                help, new ShellScreen.Look(Glyphs.ASCII, "CadetCoder test"), settings);
    }

    private static String text(Buffer buffer) {
        StringBuilder out = new StringBuilder();
        for (int y = 0; y < buffer.height(); y++) {
            for (int x = 0; x < buffer.width(); x++) {
                out.append(buffer.get(x, y).symbol());
            }
            out.append('\n');
        }
        return out.toString();
    }

    @Test
    public void theFourRegionsAreDrawnWithWhatTheTranscriptSays() {
        transcript.beginSegment(ShellTranscript.Kind.SYSTEM, "Notes");
        transcript.appendLine("hello from the transcript");
        Buffer buffer = Buffer.empty(new Rect(0, 0, WIDTH, HEIGHT));

        screen().render(Frame.forTesting(buffer));

        String drawn = text(buffer);
        assertThat(drawn).contains("CadetCoder test");
        assertThat(drawn).contains("Console");
        assertThat(drawn).contains("hello from the transcript");
    }

    @Test
    public void theCornerSaysANoticeWhileOneIsUp() {
        flash.show("copied 3 chars");
        Buffer buffer = Buffer.empty(new Rect(0, 0, WIDTH, HEIGHT));

        screen().render(Frame.forTesting(buffer));

        assertThat(text(buffer)).contains("copied 3 chars");
    }

    @Test
    public void theHelpIsDrawnAloneWhileItIsUp() {
        when(help.isVisible()).thenReturn(true);
        Buffer buffer = Buffer.empty(new Rect(0, 0, WIDTH, HEIGHT));
        Frame  frame  = Frame.forTesting(buffer);

        screen().render(frame);

        verify(help).render(eq(frame), eq(frame.area()), any());
        assertThat(text(buffer)).doesNotContain("Console");
    }
}
