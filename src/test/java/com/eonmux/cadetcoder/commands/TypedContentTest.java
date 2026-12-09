package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

public class TypedContentTest {

    private static final String NL = System.lineSeparator();

    private final CommandLog  log = new CommandLog((step, detail) -> { },
                                                   (operation, message) -> { },
                                                   (operation, message) -> { });
    private InputStream       originalIn;
    private TestOutputCapture output;

    @Before
    public void setUp() {
        originalIn = System.in;
        output     = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        System.setIn(originalIn);
    }

    @Test
    public void readsLinesUpToEof() {
        type("first\nsecond\nEOF\nignored\n");

        Optional<String> content = new TypedContent(log, () -> false).read(new ContentLimit(1024));

        assertThat(content).contains("first" + NL + "second" + NL);
    }

    @Test
    public void endsAtTheEndOfInput() {
        type("only\n");

        Optional<String> content = new TypedContent(log, () -> false).read(new ContentLimit(1024));

        assertThat(content).contains("only" + NL);
    }

    @Test
    public void refusesContentThatWouldGoOverTheLimit() {
        type("abcd\nEOF\n");

        Optional<String> content = new TypedContent(log, () -> false).read(new ContentLimit(3));

        assertThat(content).isEmpty();
        assertThat(output.getAllOutput()).contains("Content size exceeds maximum limit");
    }

    @Test
    public void stopsWhenAskedAtTheHundredthLine() {
        type("line\n".repeat(100) + "EOF\n");

        Optional<String> content = new TypedContent(log, () -> true).read(new ContentLimit(1024 * 1024));

        assertThat(content).isEmpty();
        assertThat(output.getAllOutput()).contains("Operation interrupted by user");
    }

    @Test
    public void doesNotAskAboutStoppingBeforeTheHundredthLine() {
        type("line\n".repeat(99) + "EOF\n");

        Optional<String> content = new TypedContent(log, () -> true).read(new ContentLimit(1024 * 1024));

        assertThat(content).isPresent();
    }

    private static void type(String input) {
        System.setIn(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
    }
}
