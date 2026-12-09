package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reading a cell's source as the person types it, outside the TUI.
 */
public class InteractiveCellSourceTest {

    private InputStream       wasIn;
    private TestOutputCapture output;

    @Before
    public void setUp() {
        wasIn  = System.in;
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        System.setIn(wasIn);
    }

    private static void typed(String text) {
        System.setIn(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void theLinesBeforeEofAreTheSource() {
        typed("first\nsecond\nEOF\nafter\n");

        assertThat(InteractiveCellSource.read()).isEqualTo("first\nsecond\n");
    }

    @Test
    public void theEndOfInputEndsTheSourceToo() {
        typed("only line\n");

        assertThat(InteractiveCellSource.read()).isEqualTo("only line\n");
    }

    @Test
    public void nothingTypedIsAnEmptySource() {
        typed("EOF\n");

        assertThat(InteractiveCellSource.read()).isEmpty();
    }

    @Test
    public void thePersonIsToldHowToFinish() {
        typed("");

        InteractiveCellSource.read();

        assertThat(output.getAllOutput()).contains("type 'EOF' on a new line to finish");
    }
}
