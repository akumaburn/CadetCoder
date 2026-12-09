package com.eonmux.cadetcoder.logging;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Where a log line came from is the thread that logged it and the first frame outside logging. */
public class LogOriginTest {

    @Test
    public void theOriginIsTheCallingThread() {
        Thread current = Thread.currentThread();

        LogOrigin origin = LogOrigin.ofCurrentThread();

        assertThat(origin.threadName()).isEqualTo(current.getName());
        assertThat(origin.threadId()).isEqualTo(current.getId());
    }

    @Test
    public void theInvokingClassIsNeverPartOfTheLoggingMachinery() {
        LogOrigin origin = LogOrigin.ofCurrentThread();

        assertThat(origin.invokingClass())
                .doesNotStartWith("com.eonmux.cadetcoder.logging.")
                .doesNotStartWith("java.lang.Thread.")
                .matches(".+\\..+:-?\\d+");
    }
}
