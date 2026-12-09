package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.RequestMetrics;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.CollapsedOutput;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.function.Supplier;

/**
 * The lines a completed request prints about itself: what it cost, and what its retries cost.
 *
 * <p>Shown by default because they are the only feedback a user gets about what a request cost and
 * how long it took -- there is no streaming, so the terminal is otherwise silent for the whole
 * duration of a call. Suppress them with {@code -Dcadet.metrics.show=false} for scripted runs whose
 * output is parsed.</p>
 *
 * <p>Hidden with the rest of a turn's bookkeeping in the shell: what a request cost is worth having
 * and is not what the run is doing, and one of these lines per iteration pushed the work itself off
 * the screen. A focused result carries them.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
final class RequestReport {

    private static final String SHOW_PROPERTY = "cadet.metrics.show";

    private RequestReport() {
    }

    /**
     * Prints the per-request metrics line.
     *
     * @param requestMetrics the completed request's figures
     * @param recorder       the recorder, consulted for the session-wide rate
     */
    static void printMetrics(RequestMetrics requestMetrics, RequestMetricsRecorder recorder) {
        if (shown()) {
            printHidden(() -> requestMetrics.toSummaryLine(recorder.windowTokensPerSecond(),
                                                           recorder.windowSeconds()));
        }
    }

    /**
     * Says what the attempts that did not answer cost in wall clock.
     *
     * <h2>Why it is a separate line</h2>
     *
     * <p>The figures above it describe one call: the one that produced the text being returned.
     * Folding the failed attempts and the pauses between them into that duration made a fast model
     * look slow on exactly the requests where something had already gone wrong, and there was no
     * way to tell the two apart afterwards. Said separately, the duration stays a duration and the
     * retries stay visible.</p>
     *
     * @param attempt      the attempt that answered, 1-based
     * @param waitedMillis how long was spent pausing between attempts
     */
    static void printRetryCost(int attempt, long waitedMillis) {
        if (attempt <= 1 || !shown()) {
            return;
        }
        int earlier = attempt - 1;
        String line = "Answered on attempt " + attempt + "; the " + earlier + " attempt"
                      + (earlier == 1 ? "" : "s") + " before it and "
                      + RequestMetrics.formatDuration(waitedMillis)
                      + " of waiting are not in the time above.";
        printHidden(() -> line);
    }

    private static boolean shown() {
        return Boolean.parseBoolean(System.getProperty(SHOW_PROPERTY, "true"));
    }

    /**
     * Prints one informational line, hidden with the turn's bookkeeping.
     *
     * <p>The line is an optional part of a request that has already been answered and recorded. It
     * is printed from inside the attempt, where anything thrown would be taken for a failed attempt
     * and the request sent, billed and recorded again; so a line that cannot be written is logged
     * and left out.</p>
     *
     * @param line what to print
     */
    private static void printHidden(Supplier<String> line) {
        try {
            CollapsedOutput.hiding(() -> OutputFormatter.printInfo(line.get()));
        } catch (RuntimeException e) {
            DebugLogger.getInstance().warn("RequestReport", "A request's report line was not printed",
                                           e);
        }
    }
}
