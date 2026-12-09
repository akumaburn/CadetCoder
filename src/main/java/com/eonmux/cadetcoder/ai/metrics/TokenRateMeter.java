package com.eonmux.cadetcoder.ai.metrics;

import com.eonmux.cadetcoder.util.Ticker;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Throughput over a trailing time window, in tokens per second.
 *
 * <h2>What the number means</h2>
 *
 * <p>Every completed request contributes its output tokens, stamped with the moment the request
 * finished. The rate is the tokens contributed within the last {@link #DEFAULT_WINDOW_MILLIS
 * window} divided by the window length, so it answers "how fast is this session producing output
 * right now" and decays to zero when nothing is happening.</p>
 *
 * <p>Requests are not streamed, so output arrives in one lump when a request completes rather than
 * continuously. That makes the meter bursty by nature: a single 400-token reply lands as 400 tokens
 * at one instant and then decays over the following seconds. It is a session-level throughput
 * indicator, not a live decoder speed -- {@link RequestMetrics#tokensPerSecond()} is the right
 * number for "how fast did THAT request generate".</p>
 *
 * <p>Thread-safe: the agentic loop can complete a request on a worker thread while the TUI renders
 * the rate on another.</p>
 */
public final class TokenRateMeter {

    /** The trailing window the rate is computed over. */
    public static final long DEFAULT_WINDOW_MILLIS = 5_000L;

    private final long   windowMillis;
    private final long   windowNanos;
    private final Ticker ticker;

    /** Samples inside the window, oldest first. Pruned on every read and write. */
    private final Deque<Sample> samples = new ArrayDeque<>();

    private long tokensInWindow;

    private static final class Sample {
        /** The ticker's reading when the tokens were recorded. */
        private final long recordedNanos;
        private final long tokens;

        private Sample(long recordedNanos, long tokens) {
            this.recordedNanos = recordedNanos;
            this.tokens        = tokens;
        }
    }

    /**
     * Creates a meter over the default five-second window.
     *
     * @param ticker what the window is measured on
     */
    public TokenRateMeter(Ticker ticker) {
        this(DEFAULT_WINDOW_MILLIS, ticker);
    }

    /**
     * Creates a meter with an explicit window.
     *
     * @param windowMillis the trailing window length; must be positive
     * @param ticker       what the window is measured on: a ticker, so a step of the wall clock
     *                     neither empties the window nor holds samples in it
     */
    public TokenRateMeter(long windowMillis, Ticker ticker) {
        if (windowMillis <= 0) {
            throw new IllegalArgumentException("windowMillis must be positive, got " + windowMillis);
        }
        this.windowMillis = windowMillis;
        this.windowNanos  = TimeUnit.MILLISECONDS.toNanos(windowMillis);
        this.ticker       = Objects.requireNonNull(ticker, "ticker");
    }

    /**
     * Records tokens produced now.
     *
     * @param tokens how many tokens were produced; non-positive values are ignored
     */
    public synchronized void record(long tokens) {
        if (tokens <= 0) {
            return;
        }
        long now = ticker.nanos();
        prune(now);
        samples.addLast(new Sample(now, tokens));
        tokensInWindow += tokens;
    }

    /**
     * The current rate.
     *
     * @return tokens per second over the trailing window; {@code 0.0} when the window is empty
     */
    public synchronized double tokensPerSecond() {
        prune(ticker.nanos());
        if (tokensInWindow == 0) {
            return 0.0;
        }
        return tokensInWindow / (windowMillis / 1000.0);
    }

    /**
     * @return how many tokens fall inside the trailing window right now
     */
    public synchronized long tokensInWindow() {
        prune(ticker.nanos());
        return tokensInWindow;
    }

    /** Forgets every sample. */
    public synchronized void reset() {
        samples.clear();
        tokensInWindow = 0;
    }

    /** @return the window length in milliseconds */
    public long windowMillis() {
        return windowMillis;
    }

    /**
     * Drops samples that have fallen out of the trailing window.
     *
     * @param now the ticker's current reading; readings are compared by their difference only
     */
    private void prune(long now) {
        while (!samples.isEmpty() && now - samples.peekFirst().recordedNanos >= windowNanos) {
            tokensInWindow -= samples.removeFirst().tokens;
        }
    }
}
