package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A notice in the console's corner stays up for a fixed number of ticks and then goes, and every
 * change asks for exactly one redraw.
 */
public class AnoticeShowsForAWhileThenGoesTest {

    private final ShellRepaint repaint = new ShellRepaint();
    private final ShellFlash   flash   = new ShellFlash(repaint);

    @Test
    public void aRedrawAskedForIsTakenOnce() {
        repaint.request();

        assertThat(repaint.take()).isTrue();
        assertThat(repaint.take()).isFalse();
    }

    @Test
    public void nothingIsShownBeforeANoticeIsGiven() {
        assertThat(flash.current()).isNull();
        assertThat(flash.isShowing()).isFalse();
        assertThat(flash.tick()).isFalse();
    }

    @Test
    public void aNoticeIsShownAndAsksForARedraw() {
        flash.show("copied 3 chars");

        assertThat(flash.current()).isEqualTo("copied 3 chars");
        assertThat(flash.isShowing()).isTrue();
        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void aNoticeGoesOnItsLastTick() {
        flash.show("copied 3 chars");

        for (int i = 1; i < ShellFlash.TICKS; i++) {
            assertThat(flash.tick()).isTrue();
        }
        assertThat(flash.current()).isEqualTo("copied 3 chars");

        assertThat(flash.tick()).isTrue();

        assertThat(flash.current()).isNull();
        assertThat(flash.isShowing()).isFalse();
        assertThat(flash.tick()).isFalse();
    }

    @Test
    public void anEmptyNoticeShowsNothing() {
        flash.show("");

        assertThat(flash.current()).isNull();
        assertThat(flash.isShowing()).isFalse();
    }
}
