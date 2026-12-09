package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.AnsiStripper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** What counts as a match, the shape of the output, and the lines kept around each match. */
class GrepMatchingTest {

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    @Test
    void contextAskedForAroundFillsWhicheverSideWasNotAskedForItself() {
        assertThat(GrepContext.asked(0, 0, 2)).isEqualTo(new GrepContext(2, 2));
        assertThat(GrepContext.asked(1, 0, 3)).isEqualTo(new GrepContext(1, 3));
        assertThat(GrepContext.asked(0, 0, 0).wanted()).isFalse();
    }

    @Test
    void aRunThatShowsNoLinesKeepsNoContext() {
        GrepContext context = new GrepContext(2, 2);

        assertThat(new GrepMatching(false, true, false, context).keptContext()).isEqualTo(GrepContext.NONE);
        assertThat(new GrepMatching(false, false, true, context).keptContext()).isEqualTo(GrepContext.NONE);
        assertThat(new GrepMatching(true, false, false, context).keptContext()).isEqualTo(context);
    }

    @Test
    void anInvertedMatchShowsLinesWithoutHighlightingThem() {
        GrepMatching inverted = new GrepMatching(true, false, false, null);

        assertThat(inverted.showsLines()).isTrue();
        assertThat(inverted.highlights()).isFalse();
        assertThat(inverted.context()).isEqualTo(GrepContext.NONE);
    }

    @Test
    void countAndFilesTogetherKeepFilesAndSaySo() {
        GrepMatching both = new GrepMatching(false, true, true, GrepContext.NONE);

        GrepMatching one = both.withOneOutputShape(TestServices.create().command(GrepCommand.class));

        assertThat(one.countOnly()).isFalse();
        assertThat(one.filesOnly()).isTrue();
        assertThat(AnsiStripper.strip(output.getAllOutput()))
                .contains("Both --count and --files-with-matches options specified")
                .contains("Using --files-with-matches option (showing file names only)");
    }

    @Test
    void aSingleOutputShapeIsLeftAsItIs() {
        GrepMatching count = new GrepMatching(false, true, false, GrepContext.NONE);

        assertThat(count.withOneOutputShape(TestServices.create().command(GrepCommand.class))).isSameAs(count);
        assertThat(output.getAllOutput()).isEmpty();
    }
}
