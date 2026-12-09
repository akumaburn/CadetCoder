package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ui.Glyphs;

import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The keys that move about the console: paging and jumping the live transcript, scrolling a focused
 * result, opening the overview of background work, and leaving focus again.
 */
public class TheConsoleIsMovedAboutByKeysTest {

    private static final int ROWS = 4;

    private final ShellConsoleView console    =
            new ShellConsoleView(new BackgroundPanes(new WorkerRegistry(), new JobRegistry(ManualTicker.standing())));
    private final ShellRepaint     repaint    = new ShellRepaint();
    private final ShellFlash       flash      = new ShellFlash(repaint);
    private final ShellSelection   selection  = new ShellSelection(
            console, new ShellClipboard(mock(ShellTerminal.class), flash, Glyphs.ASCII), repaint);
    private final ShellNavigation  navigation =
            new ShellNavigation(console, selection, flash, repaint);

    @BeforeEach
    public void drawALongTranscript() {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            lines.add("line " + i);
        }
        console.setViewportHeight(ROWS);
        console.resolveScroll(lines.size(), ROWS);
        console.publish(new ShellHitMap(lines, new int[lines.size()], 0, 0, 40, ROWS,
                                        console.scroll()));
    }

    @Test
    public void pageUpLeavesTheTailAndPageDownComesBack() {
        navigation.pageUp();

        assertThat(console.isFollowingTail()).isFalse();
        assertThat(repaint.take()).isTrue();

        navigation.goTail();

        assertThat(console.isFollowingTail()).isTrue();
    }

    @Test
    public void goTopLeavesTheTail() {
        navigation.goTop();

        assertThat(console.isFollowingTail()).isFalse();
        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void upAndDownAreNotTheConsolesInTheLiveView() {
        assertThat(navigation.lineBy(-1)).isFalse();
        assertThat(navigation.lineBy(1)).isFalse();
    }

    @Test
    public void upAndDownScrollAFocusedResult() {
        console.focusSegmentAt(0, 0);

        assertThat(navigation.lineBy(1)).isTrue();
        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void theOverviewOpensFocusedAndTakesUpAndDown() {
        navigation.openOverview();

        assertThat(navigation.showingOverview()).isTrue();
        assertThat(navigation.lineBy(1)).isTrue();
    }

    @Test
    public void openingTheOverviewDropsALiveSelection() {
        selection.begin(MouseEvent.press(MouseButton.LEFT, 0, 0));
        selection.extend(MouseEvent.drag(MouseButton.LEFT, 4, 0));
        assertThat(selection.hasText()).isTrue();

        navigation.openOverview();

        assertThat(selection.isActive()).isFalse();
    }

    @Test
    public void leavingFocusReturnsToTheLiveView() {
        navigation.openOverview();
        repaint.take();

        navigation.exitFocus();

        assertThat(console.isFocused()).isFalse();
        assertThat(navigation.showingOverview()).isFalse();
        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void leavingFocusWhenThereIsNoneAsksForNothing() {
        navigation.exitFocus();

        assertThat(repaint.take()).isFalse();
    }

    @Test
    public void aFocusedResultIsNotTheOverview() {
        console.focusSegmentAt(0, 0);

        assertThat(navigation.showingOverview()).isFalse();
    }

    @Test
    public void scrollingAFocusedResultScrollsItAndNotTheTranscript() {
        console.focusSegmentAt(0, 0);

        navigation.scrollBy(3);

        assertThat(console.isFollowingTail()).isTrue();
        assertThat(repaint.take()).isTrue();
    }
}
