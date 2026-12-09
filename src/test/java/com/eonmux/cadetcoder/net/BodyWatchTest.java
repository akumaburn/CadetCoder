package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class BodyWatchTest {

    @AfterEach
    void tearDown() {
        Thread.interrupted();
    }

    /** A body that records being closed, and lets a test wait for it. */
    private static final class Body extends InputStream {
        private final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public int read() {
            return -1;
        }

        @Override
        public void close() {
            closed.countDown();
        }

        boolean closedWithin(long seconds) throws InterruptedException {
            return closed.await(seconds, TimeUnit.SECONDS);
        }
    }

    @Test
    void aWatchNamesTheDeadlineItKeepsAndIsNotExpiredAtTheStart() {
        // Act
        try (BodyWatch watch = BodyWatch.over(new Body(), 30)) {

            // Assert
            assertThat(watch.seconds()).isEqualTo(30);
            assertThat(watch.expired()).isFalse();
        }
    }

    @Test
    void aDeadlineBelowOneSecondIsReadAsOne() {
        // Act
        try (BodyWatch watch = BodyWatch.over(new Body(), 0)) {

            // Assert
            assertThat(watch.seconds()).isEqualTo(1);
        }
    }

    @Test
    void aBodyStillBeingReadAtTheDeadlineIsClosed() throws InterruptedException {
        // Arrange
        Body body = new Body();

        // Act
        try (BodyWatch watch = BodyWatch.over(body, 1)) {

            // Assert
            assertThat(body.closedWithin(5)).isTrue();
            assertThat(watch.expired()).isTrue();
        }
    }

    /**
     * The reader waits at a monitor the test holds. Entering a monitor is the one wait that neither
     * throws on an interrupt nor clears the flag, which is what a reader blocked on a socket does,
     * and the flag is what the watch looks at.
     */
    @Test
    void aReaderThatIsInterruptedHasItsBodyClosed() throws InterruptedException {
        // Arrange
        Body           body    = new Body();
        Object         gate    = new Object();
        CountDownLatch watched = new CountDownLatch(1);
        Thread reader = new Thread(() -> {
            BodyWatch watch = BodyWatch.over(body, 600);
            watched.countDown();
            synchronized (gate) {
                watch.close();
            }
        });
        synchronized (gate) {
            reader.start();
            assertThat(watched.await(5, TimeUnit.SECONDS)).isTrue();

            // Act
            reader.interrupt();

            // Assert
            assertThat(body.closedWithin(5)).isTrue();
        }
        reader.join(5_000);
    }

    @Test
    void aClosedWatchLeavesTheBodyToTheReader() throws InterruptedException {
        // Arrange
        Body body = new Body();

        // Act
        BodyWatch.over(body, 1).close();

        // Assert
        assertThat(body.closedWithin(2)).isFalse();
        body.close();
    }
}
