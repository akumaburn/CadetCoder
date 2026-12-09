package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Circuit breaker implementation for AI parsing reliability.
 * Prevents cascading failures when AI responses are consistently failing to parse.
 *
 * <p>Thread-safe: its state and counters are atomics, so one breaker may guard operations run from
 * several threads.</p>
 */
public final class CircuitBreaker {

    private final DebugLogger debugLogger;
    private final int failureThreshold;
    private final long retryAfterMs;
    private final Ticker ticker;

    private final AtomicInteger failureCount = new AtomicInteger(0);
    private final AtomicInteger successCount = new AtomicInteger(0);
    /** The ticker's reading at the last failure; read only once the circuit has opened. */
    private final AtomicLong lastFailureNanos = new AtomicLong(0);
    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);

    /**
     * @param failureThreshold how many consecutive failures open the circuit
     * @param retryAfterMs     how long an open circuit waits before it lets one operation through
     * @param ticker           what that wait is measured on
     */
    public CircuitBreaker(int failureThreshold, long retryAfterMs, Ticker ticker) {
        this.debugLogger = DebugLogger.getInstance();
        this.failureThreshold = failureThreshold;
        this.retryAfterMs = retryAfterMs;
        this.ticker = Objects.requireNonNull(ticker, "ticker");

        debugLogger.debug("CircuitBreaker",
            String.format("Initialized: threshold=%d, retryAfter=%dms", failureThreshold, retryAfterMs));
    }

    /**
     * Default circuit breaker with reasonable defaults for AI parsing.
     *
     * @param ticker what the minute is measured on
     * @return a breaker that opens after five consecutive failures and retries after a minute
     */
    public static CircuitBreaker defaultInstance(Ticker ticker) {
        return new CircuitBreaker(
            5,     // Fail after 5 consecutive failures
            60000, // Wait 1 minute before retrying after circuit opens
            ticker
        );
    }

    /**
     * Executes a parsing operation with circuit breaker protection.
     *
     * @param operation The parsing operation to execute
     * @param <T>       what the operation produces
     * @return The result of the operation
     * @throws CircuitBreakerException if the circuit is open
     */
    public <T> T execute(ParseOperation<T> operation) throws CircuitBreakerException {
        State currentState = checkState();
        if (currentState == State.OPEN) {
            debugLogger.warn("CircuitBreaker", "Circuit is OPEN - rejecting operation");
            throw new CircuitBreakerException("Circuit breaker is OPEN due to too many failures");
        }
        if (currentState == State.HALF_OPEN) {
            debugLogger.debug("CircuitBreaker", "Circuit is HALF_OPEN - attempting operation");
        }
        return executeWithMonitoring(operation, currentState);
    }

    /**
     * Runs the operation and counts how it ended.
     *
     * <p>Counted in a {@code finally} because the circuit opens on consecutive failures of any
     * kind, and a failure is the caller's to handle: it leaves here unchanged.</p>
     *
     * @param entered the state the circuit was in when the operation was let through; an operation
     *                let through a half-open circuit is the test of whether to close it
     */
    private <T> T executeWithMonitoring(ParseOperation<T> operation, State entered) {
        long    started   = ticker.nanos();
        boolean succeeded = false;
        try {
            T result = operation.execute();
            succeeded = true;
            return result;
        } finally {
            if (succeeded) {
                onSuccess(entered);
            } else {
                onFailure(ticker.since(started).toMillis(), entered);
            }
        }
    }

    private void onSuccess(State entered) {
        int currentSuccesses = successCount.incrementAndGet();
        if (entered == State.HALF_OPEN && state.get() == State.HALF_OPEN) {
            // Test call succeeded in half-open state - close the circuit
            state.set(State.CLOSED);
            failureCount.set(0);
            debugLogger.info("CircuitBreaker", "Circuit CLOSED - test call succeeded");
        } else if (state.get() == State.CLOSED) {
            // Reset failure count on successful calls in closed state
            failureCount.set(0);
        }
        debugLogger.debug("CircuitBreaker",
            String.format("Operation succeeded (total successes: %d)", currentSuccesses));
    }

    private void onFailure(long duration, State entered) {
        int currentFailures = failureCount.incrementAndGet();
        lastFailureNanos.set(ticker.nanos());
        debugLogger.warn("CircuitBreaker",
            String.format("Operation failed in %dms (failure count: %d)", duration, currentFailures));

        if (entered == State.HALF_OPEN && state.get() == State.HALF_OPEN) {
            // Test call failed in half-open state - reopen the circuit
            state.set(State.OPEN);
            debugLogger.warn("CircuitBreaker", "Circuit OPENED - test call failed");
        } else if (currentFailures >= failureThreshold && state.get() == State.CLOSED) {
            // Too many failures in closed state - open the circuit
            state.set(State.OPEN);
            debugLogger.warn("CircuitBreaker",
                String.format("Circuit OPENED - failure threshold reached (%d failures)", currentFailures));
        }
    }

    private State checkState() {
        State currentState = state.get();
        if (currentState != State.OPEN) {
            return currentState;
        }
        long timeSinceLastFailure = ticker.since(lastFailureNanos.get()).toMillis();
        // Time to try again - move to half-open
        if (timeSinceLastFailure >= retryAfterMs && state.compareAndSet(State.OPEN, State.HALF_OPEN)) {
            debugLogger.info("CircuitBreaker",
                String.format("Circuit HALF_OPEN - retrying after %dms", timeSinceLastFailure));
            return State.HALF_OPEN;
        }
        return currentState;
    }

    /**
     * An operation the breaker guards.
     *
     * @param <T> what it produces
     */
    @FunctionalInterface
    public interface ParseOperation<T> {

        /** @return what the operation produced */
        T execute();
    }

    /** Where the circuit stands. */
    public enum State {
        CLOSED,    // Normal operation
        OPEN,      // Blocking all operations due to failures
        HALF_OPEN  // Testing if service has recovered
    }

    /** Thrown in place of an operation that was refused because the circuit is open. */
    public static final class CircuitBreakerException extends Exception {

        private static final long serialVersionUID = 1L;

        /** @param message why the operation was refused */
        public CircuitBreakerException(String message) {
            super(message);
        }
    }
}
