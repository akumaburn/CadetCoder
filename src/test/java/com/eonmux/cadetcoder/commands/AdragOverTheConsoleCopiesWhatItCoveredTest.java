package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ui.Glyphs;

import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * A drag over the live console selects what it covers and copies it on release; a press that
 * never moves opens the result under the pointer instead; the wheel scrolls.
 *
 * <p>Driven through {@link ShellMouse} against a real {@link ShellConsoleView} that has been told
 * what the last frame drew, so each gesture lands where a real one would. Only the terminal is
 * stood in for: it is where the clipboard escape would be written.</p>
 */
public class AdragOverTheConsoleCopiesWhatItCoveredTest {

    private static final List<String> LINES =
            List.of("alpha one", "bravo two", "charlie three", "delta four");

    private final ShellConsoleView console   =
            new ShellConsoleView(new BackgroundPanes(new WorkerRegistry(), new JobRegistry(ManualTicker.standing())));
    private final ShellRepaint     repaint   = new ShellRepaint();
    private final ShellFlash       flash     = new ShellFlash(repaint);
    private final ShellTerminal    terminal  = mock(ShellTerminal.class);
    private final ShellSelection   selection = new ShellSelection(
            console, new ShellClipboard(terminal, flash, Glyphs.ASCII), repaint);
    private final ShellNavigation  navigation =
            new ShellNavigation(console, selection, flash, repaint);
    private final ShellMouse       mouse     =
            new ShellMouse(selection, navigation, new PromptHandshake());

    @BeforeEach
    public void drawFourLinesOfTwoResults() {
        console.setViewportHeight(LINES.size());
        console.publish(new ShellHitMap(LINES, new int[] {1, 1, 2, 2}, 0, 0, 40, LINES.size(), 0));
    }

    @Test
    public void aDragAlongOneLineCopiesTheCharactersItCovered() {
        mouse.onMouse(MouseEvent.press(MouseButton.LEFT, 0, 0));
        mouse.onMouse(MouseEvent.drag(MouseButton.LEFT, 5, 0));
        mouse.onMouse(MouseEvent.release(MouseButton.LEFT, 5, 0));

        verify(terminal).copy("alpha");
        assertThat(flash.current()).contains("copied 5 chars");
    }

    @Test
    public void aDragIsSelectingUntilTheButtonIsLetGo() {
        mouse.onMouse(MouseEvent.press(MouseButton.LEFT, 0, 1));

        assertThat(selection.isSelecting()).isTrue();

        mouse.onMouse(MouseEvent.release(MouseButton.LEFT, 0, 1));

        assertThat(selection.isSelecting()).isFalse();
    }

    @Test
    public void aPressThatNeverMovedOpensTheResultUnderThePointer() {
        mouse.onMouse(MouseEvent.press(MouseButton.LEFT, 3, 2));
        boolean redraw = mouse.onMouse(MouseEvent.release(MouseButton.LEFT, 3, 2));

        assertThat(redraw).isTrue();
        assertThat(console.isFocused()).isTrue();
        assertThat(console.focusedSegment()).isEqualTo(2);
        verify(terminal, never()).copy(anyString());
    }

    @Test
    public void aPressOnAFocusedResultStartsNoSelection() {
        console.focusSegmentAt(0, 0);

        boolean consumed = mouse.onMouse(MouseEvent.press(MouseButton.LEFT, 0, 0));

        assertThat(consumed).isTrue();
        assertThat(selection.isSelecting()).isFalse();
    }

    @Test
    public void theWheelScrollsTheConsoleAndAsksForARedraw() {
        boolean redraw = mouse.onMouse(MouseEvent.scrollUp(2, 2));

        assertThat(redraw).isTrue();
        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void aMoveWithNoButtonDownIsNotTheShells() {
        assertThat(mouse.onMouse(MouseEvent.move(2, 2))).isFalse();
    }

    @Test
    public void copyingWithNothingSelectedSaysHowToSelect() {
        selection.copy();

        verify(terminal, never()).copy(anyString());
        assertThat(flash.current()).contains("nothing selected");
    }

    @Test
    public void copyThenClearLeavesNoSelectionBehind() {
        mouse.onMouse(MouseEvent.press(MouseButton.LEFT, 0, 0));
        mouse.onMouse(MouseEvent.drag(MouseButton.LEFT, 5, 0));

        selection.copyThenClear();

        verify(terminal).copy("alpha");
        assertThat(selection.isActive()).isFalse();
        assertThat(selection.hasText()).isFalse();
    }

    @Test
    public void selectModeTogglesAndDropsTheSelectionEachWay() {
        mouse.onMouse(MouseEvent.press(MouseButton.LEFT, 0, 0));
        mouse.onMouse(MouseEvent.drag(MouseButton.LEFT, 5, 0));

        selection.toggleSelectMode();

        assertThat(selection.isSelectMode()).isTrue();
        assertThat(selection.isActive()).isFalse();

        selection.toggleSelectMode();

        assertThat(selection.isSelectMode()).isFalse();
    }

    @Test
    public void aPressOutsideTheDrawnLinesSelectsNothing() {
        console.publish(ShellHitMap.NONE);

        mouse.onMouse(MouseEvent.press(MouseButton.LEFT, 0, 0));

        assertThat(selection.isSelecting()).isFalse();
        assertThat(selection.isActive()).isFalse();
    }

    @Test
    public void forgettingDropsTheSelectionWithoutAskingForARedraw() {
        mouse.onMouse(MouseEvent.press(MouseButton.LEFT, 0, 0));
        mouse.onMouse(MouseEvent.drag(MouseButton.LEFT, 5, 0));
        repaint.take();

        selection.forget();

        assertThat(selection.isActive()).isFalse();
        assertThat(selection.isSelecting()).isFalse();
        assertThat(repaint.take()).isFalse();
    }
}
