package com.eonmux.cadetcoder.ai;

/**
 * The pause between two attempts at one request, at the layer every completion funnels through.
 *
 * <p>Configurable rather than hardcoded for two reasons. A fixed second per attempt is wrong for a
 * local model that answers in milliseconds, and it is wrong for a test, which pays it in wall clock
 * to observe a retry it already knows will happen. {@code 0} disables the pause.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
final class RetryBackoff {

    /** System property scaling the pause; {@code 0} removes it. */
    static final String PROPERTY = "cadet.ai.retryBackoffMs";

    /** Default pause, multiplied by the attempt number. */
    static final long DEFAULT_MILLIS = 1000L;

    private RetryBackoff() {
    }

    /**
     * @param attempt 1-based number of the attempt that just failed
     * @return milliseconds to wait; an unparseable or negative override falls back to the default
     *         rather than failing the run
     */
    static long millisAfter(int attempt) {
        return configuredBase() * Math.max(1, attempt);
    }

    /**
     * Waits before the next attempt.
     *
     * @param attempt 1-based number of the attempt that just failed
     * @return how long was waited, so the caller can report it apart from the attempt that answered
     * @throws InterruptedException when the caller is interrupted while waiting
     */
    static long pauseAfter(int attempt) throws InterruptedException {
        long delay = millisAfter(attempt);
        if (delay > 0) {
            Thread.sleep(delay);
        }
        return delay;
    }

    private static long configuredBase() {
        String configured = System.getProperty(PROPERTY);
        if (configured == null || configured.isBlank()) {
            return DEFAULT_MILLIS;
        }
        try {
            long value = Long.parseLong(configured.trim());
            return value >= 0 ? value : DEFAULT_MILLIS;
        } catch (NumberFormatException unparseable) {
            return DEFAULT_MILLIS;
        }
    }
}
