package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class ContentLimitTest {

    private final List<String> errors = new ArrayList<>();
    private final CommandLog   log    = new CommandLog((step, detail) -> { },
                                                       (operation, message) -> { },
                                                       (operation, message) -> errors.add(operation + "|" + message));
    private TestOutputCapture  output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void admitsContentUpToTheLimit() {
        assertThat(new ContentLimit(10).admits(10)).isTrue();
    }

    @Test
    public void refusesContentOverTheLimit() {
        assertThat(new ContentLimit(10).admits(11)).isFalse();
    }

    @Test
    public void reportsTheLimitInMegabytes() {
        new ContentLimit(5L * 1024 * 1024).reportExceeded(log, "Interactive input");

        assertThat(output.getAllOutput()).contains("Content size exceeds maximum limit (5MB)");
        assertThat(errors).containsExactly("Interactive input|Content size exceeds maximum limit");
    }

    @Test
    public void readsTheConfiguredLimit() {
        assertThat(ContentLimit.configured(new Configuration().getSecurity()).maxBytes()).isPositive();
    }
}
