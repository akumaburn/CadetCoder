package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.ColorTheme;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.ui.AnsiStripper;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How one line of grep's output is written. */
class GrepLineFormatTest {

    private static final ColorTheme THEME = new ActiveThemes(new Configuration().getUi()).consoleTheme();

    private static GrepMatch aMatchAt(int lineNumber, String line, int start, int end) {
        GrepMatch match = new GrepMatch(lineNumber, line);
        match.addMatchPosition(start, end);
        return match;
    }

    @Test
    void withoutLineNumbersTheLineIsWrittenAsItIs() {
        GrepLineFormat format = new GrepLineFormat(false, false, false, THEME);

        assertThat(format.rendered(aMatchAt(3, "int total = 0;", 4, 9))).isEqualTo("int total = 0;");
    }

    @Test
    void aMatchedLineIsNumberedWithAColon() {
        GrepLineFormat format = new GrepLineFormat(true, false, false, THEME);

        assertThat(format.rendered(aMatchAt(3, "int total = 0;", 4, 9))).isEqualTo("    3: int total = 0;");
    }

    @Test
    void aSurroundingLineIsNumberedWithADash() {
        GrepLineFormat format = new GrepLineFormat(true, false, false, THEME);

        assertThat(format.rendered(GrepMatch.context(12, "return total;"))).isEqualTo("   12- return total;");
    }

    @Test
    void theColumnOfTheFirstMatchFollowsTheLineNumberWhenAskedFor() {
        GrepLineFormat format = new GrepLineFormat(true, true, false, THEME);

        assertThat(format.rendered(aMatchAt(3, "int total = 0;", 4, 9))).isEqualTo("    3:5: int total = 0;");
    }

    @Test
    void aMatchedLineWithNoOffsetsHasNoColumn() {
        GrepLineFormat format = new GrepLineFormat(true, true, false, THEME);

        assertThat(format.rendered(new GrepMatch(7, "anything"))).isEqualTo("    7: anything");
    }

    @Test
    void highlightingChangesOnlyTheColourNeverTheText() {
        GrepMatch match = aMatchAt(1, "total and subtotal", 0, 5);
        match.addMatchPosition(13, 18);
        // An offset past the end of the line is skipped rather than allowed to throw.
        match.addMatchPosition(40, 45);

        String rendered = new GrepLineFormat(false, false, true, THEME).rendered(match);

        assertThat(AnsiStripper.strip(rendered)).isEqualTo("total and subtotal");
    }
}
