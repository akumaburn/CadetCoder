package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.util.InterruptSignal;

/**
 * The wait between two attempts at a provider request, which a stop ends at once.
 *
 * <p>A wait can be half an hour long. The shell asks a command to stop through
 * {@link InterruptSignal} as well as by interrupting its thread, and a thread blocked in one long
 * sleep would see only the second. So the wait runs in short slices and looks for both before each
 * one.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread; each call waits on the calling thread.</p>
 */
final class RetryPause {

    /** How often a wait between attempts looks for a stop. */
    static final long WAIT_SLICE_MS = 200L;

    private RetryPause() {
    }

    /**
     * Waits before the next attempt.
     *
     * @param delayMillis how long to wait; zero or less waits not at all, but still looks for a stop
     * @param exchange    the request being retried, named by the failure a stop raises
     * @throws LLMException of kind {@link LLMException.Kind#STOPPED} when a stop is asked for, or the
     *                      thread is interrupted, before the wait is over
     */
    static void pause(long delayMillis, ProviderExchange exchange) {
        // Checked before the first slice too: a wait set to zero has no slices, and a retry that
        // never looked would go on with nothing able to stop it.
        stopIfAsked(exchange);
        long remaining = delayMillis;
        while (remaining > 0) {
            stopIfAsked(exchange);
            long slice = Math.min(WAIT_SLICE_MS, remaining);
            sleep(slice, exchange);
            remaining -= slice;
        }
    }

    private static void stopIfAsked(ProviderExchange exchange) {
        if (InterruptSignal.isRequested()) {
            throw stopped(exchange, null);
        }
    }

    private static void sleep(long millis, ProviderExchange exchange) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            // Interrupted while waiting to try again, which is the same event as being interrupted
            // mid-request and is reported the same way.
            Thread.currentThread().interrupt();
            throw stopped(exchange, e);
        }
    }

    private static LLMException stopped(ProviderExchange exchange, InterruptedException cause) {
        return LLMException.stopped(exchange.provider(), exchange.model(), exchange.endpoint(), cause);
    }
}
