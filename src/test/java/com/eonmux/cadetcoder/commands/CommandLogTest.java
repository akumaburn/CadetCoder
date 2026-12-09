package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class CommandLogTest {

    private final List<String> entries = new ArrayList<>();
    private final CommandLog   log     = new CommandLog((a, b) -> entries.add("step " + a + ": " + b),
                                                        (a, b) -> entries.add("warning " + a + ": " + b),
                                                        (a, b) -> entries.add("error " + a + ": " + b));

    @Test
    public void sendsAStepToTheStepSink() {
        log.step("Parsing", "a.txt");

        assertThat(entries).containsExactly("step Parsing: a.txt");
    }

    @Test
    public void sendsAWarningToTheWarningSink() {
        log.warning("Scan", "failed");

        assertThat(entries).containsExactly("warning Scan: failed");
    }

    @Test
    public void sendsAQuietErrorToTheErrorSink() {
        log.errorQuietly("Input", "too large");

        assertThat(entries).containsExactly("error Input: too large");
    }
}
