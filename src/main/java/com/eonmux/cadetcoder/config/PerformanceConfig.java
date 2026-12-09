package com.eonmux.cadetcoder.config;

/**
 * How much of the tool's work happens at once.
 *
 * <p>The only thing this tool does in parallel is run workers, each a full agentic loop, so this
 * is about workers and says so. The binding constraint is the provider rather than the machine:
 * concurrent workers share one account and one rate limit, which is why the default is small
 * and the ceiling is {@code 8}.</p>
 */
public final class PerformanceConfig {

    /** Workers run at once out of the box. */
    public static final int DEFAULT_THREADS = 3;

    /**
     * Ceiling on the workers run at once, however it is asked for; above it, workers only
     * starve each other.
     */
    public static final int MAX_THREADS = 8;

    /** Workers allowed to run at once; see {@link #DEFAULT_THREADS}. */
    private int     threads            = DEFAULT_THREADS;
    /** Whether workers run alongside each other at all; false means one at a time. */
    private boolean parallelProcessing = true;

    public int getThreads() {
        return threads;
    }

    /**
     * @param threads workers to run at once, between one and
     *                {@link #MAX_THREADS}; the
     *                ceiling is the provider's rate limit rather than the machine's
     */
    public void setThreads(int threads) {
        this.threads = SettingCorrections.within(threads, 1, MAX_THREADS);
    }

    public boolean isParallelProcessing() {
        return parallelProcessing;
    }

    public void setParallelProcessing(boolean parallelProcessing) {
        this.parallelProcessing = parallelProcessing;
    }
}
