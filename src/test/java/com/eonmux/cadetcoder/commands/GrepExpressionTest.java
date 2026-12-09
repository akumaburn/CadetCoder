package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.AnsiStripper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** How grep's options shape the expression a pattern is compiled into. */
class GrepExpressionTest {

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
    void aPlainPatternIgnoresCaseUnlessAskedNotTo() {
        GrepExpression insensitive = new GrepExpression(false, false, false);
        GrepExpression sensitive   = new GrepExpression(false, false, true);

        assertThat(insensitive.compile("todo").matcher("A TODO here").find()).isTrue();
        assertThat(sensitive.compile("todo").matcher("A TODO here").find()).isFalse();
    }

    @Test
    void aWholeWordPatternDoesNotMatchInsideALongerWord() {
        Pattern pattern = new GrepExpression(true, false, true).compile("cat|dog");

        assertThat(pattern.matcher("a cat sat").find()).isTrue();
        assertThat(pattern.matcher("concatenate").find()).isFalse();
        assertThat(pattern.matcher("hotdogs").find()).isFalse();
    }

    @Test
    void aWholeLinePatternMatchesOnlyTheWholeLine() {
        Pattern pattern = new GrepExpression(false, true, true).compile("end");

        assertThat(pattern.matcher("end").find()).isTrue();
        assertThat(pattern.matcher("the end").find()).isFalse();
    }

    @Test
    void aPatternThatIsNotAnExpressionIsSearchedForAsTextAndTheCallerIsTold() {
        Pattern pattern = new GrepExpression(false, false, true).compile("placeBuy(");

        assertThat(pattern.matcher("order.placeBuy(42)").find()).isTrue();
        assertThat(AnsiStripper.strip(output.getAllOutput()))
                .contains("'placeBuy(' is not a regular expression")
                .contains("searched for as plain text");
    }

    @Test
    void aPosixClassIsReadAsAClass() {
        Pattern pattern = new GrepExpression(false, false, true).compile("a[[:space:]]b");

        assertThat(pattern.matcher("a b").find()).isTrue();
        assertThat(pattern.matcher("a:b").find()).isFalse();
    }
}
