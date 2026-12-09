package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.ObservabilityLogger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * One command instance serves every run of that command, and two of those runs can be in flight
 * at once: the shell's and a worker's. Each run logs its own name, its own duration and its own
 * context, whatever the other is doing.
 */
class EachRunOfACommandLogsItsOwnStateTest {

    /** A command that exposes its logging steps, so a test can drive a run by hand. */
    private static final class Logged extends LoggingCommandSupport {
        void start(String name) {
            startCommandLogging(name, new String[0]);
        }

        void note(String key, Object value) {
            addContext(key, value);
        }

        void complete(int exitCode) {
            completeCommandLogging(exitCode);
        }
    }

    @Test
    void aRunOnAnotherThreadNeitherEndsNorReadsThisOne() throws InterruptedException {
        ObservabilityLogger logger = mock(ObservabilityLogger.class);
        try (MockedStatic<ObservabilityLogger> forCommand = mockStatic(ObservabilityLogger.class)) {
            forCommand.when(() -> ObservabilityLogger.forCommand(any())).thenReturn(logger);
            Logged command = new Logged();
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch workerDone = new CountDownLatch(1);

            Thread shell = new Thread(() -> {
                command.start("read");
                command.note("filePath", "a.txt");
                started.countDown();
                await(workerDone);
                command.complete(0);
            });
            shell.start();
            await(started);
            command.start("grep");
            command.note("pattern", "TODO");
            command.complete(1);
            workerDone.countDown();
            shell.join();

            verify(logger, times(1)).commandComplete(eq("grep"), eq(1), anyLong());
            verify(logger, times(1)).commandComplete(eq("read"), eq(0), anyLong());
            assertThat(contextOf(logger, "read")).containsOnlyKeys("filePath");
            assertThat(contextOf(logger, "grep")).containsOnlyKeys("pattern");
        }
    }

    @Test
    void aCompletionWithNoRunOpenLogsNothing() {
        ObservabilityLogger logger = mock(ObservabilityLogger.class);
        try (MockedStatic<ObservabilityLogger> forCommand = mockStatic(ObservabilityLogger.class)) {
            forCommand.when(() -> ObservabilityLogger.forCommand(any())).thenReturn(logger);
            Logged command = new Logged();

            command.start("read");
            command.complete(0);
            command.complete(0);

            verify(logger, times(1)).commandComplete(eq("read"), eq(0), anyLong());
            verify(logger, never()).commandComplete(eq((String) null), anyInt(), anyLong());
        }
    }

    /** The context a run of this name was opened with, as it stood when the run ended. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> contextOf(ObservabilityLogger logger, String name) {
        ArgumentCaptor<Map<String, Object>> context = ArgumentCaptor.forClass(Map.class);
        verify(logger).commandStart(eq(name), any(), context.capture());
        return context.getValue();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
