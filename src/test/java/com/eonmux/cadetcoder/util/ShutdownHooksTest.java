package com.eonmux.cadetcoder.util;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Registering exit work never fails the caller, including from inside the exit itself. */
public class ShutdownHooksTest {

    @Test
    public void aHookIsRegisteredWhileTheProcessRuns() {
        assertThat(ShutdownHooks.register("ShutdownHooksTest", () -> { })).isTrue();
    }

    /**
     * Inside a shutdown the JVM refuses a new hook.
     *
     * <p><b>The defect</b>: the refusal is an {@link IllegalStateException}. A logger first used
     * inside the hook that saves the session threw it from its start, and the save failed with
     * "Could not save the session on exit". This runs a process whose own exit asks for a hook.</p>
     */
    @Test
    public void aHookAskedForDuringShutdownIsDeclinedWithoutThrowing() throws Exception {
        Process exiting = new ProcessBuilder(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
                "-cp", System.getProperty("java.class.path"),
                AskingOnExit.class.getName())
                .redirectErrorStream(true)
                .start();
        assertThat(exiting.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String said = new String(exiting.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(said).contains("registered during shutdown: false")
                        .doesNotContain("IllegalStateException");
    }

    /** A process that asks for a hook from inside its own shutdown. */
    public static final class AskingOnExit {
        public static void main(String[] args) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println(
                    "registered during shutdown: " + ShutdownHooks.register("late", () -> { }))));
        }
    }
}
