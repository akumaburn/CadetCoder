package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.session.SessionStore;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import java.util.function.Supplier;

/**
 * What the process does on its way out, whichever way it ends.
 *
 * <p>Each step is run on its own and absorbs whatever it throws, Throwable and not Exception. A
 * shutdown hook runs when class loading may no longer succeed, so a LinkageError here is ordinary
 * rather than exceptional -- and an Error is not an Exception, so narrower guards let it escape and
 * the process ends with a stack trace over whatever the user was looking at. A failure to save a
 * session or print a summary is not a reason to end that way either.</p>
 *
 * <p>The failure is written straight to the process's standard error, not through the console
 * router: the router is itself being torn down by then, and asking it to start up again from a
 * shutdown hook would fail in turn.</p>
 *
 * <p>Thread-safe: it holds no state; the steps run on the shutdown hook's own thread.</p>
 */
final class ExitSteps {

    private ExitSteps() {
    }

    /**
     * The hook that takes the steps.
     *
     * @param app the application whose scheduler is stopped and whose session is saved, read when
     *            the hook runs
     * @return an unstarted thread to register as a shutdown hook
     */
    static Thread hook(Supplier<Main> app) {
        return new Thread(() -> runAll(app));
    }

    private static void runAll(Supplier<Main> app) {
        step("stop the auto-commit scheduler", () -> {
            Main mainApp = app.get();
            if (mainApp != null) {
                mainApp.stopAutoCommit();
            }
        });
        // One line of "what did this session cost", printed only when at least one request
        // actually completed so a run that never called a model stays silent.
        step("report session metrics", () -> {
            Main mainApp = app.get();
            String metricsSummary = mainApp == null ? null
                    : mainApp.metrics().map(RequestMetricsRecorder::sessionSummary).orElse(null);
            if (metricsSummary != null) {
                OutputFormatter.printInfo(metricsSummary);
            }
        });
        // Only a session this run opened: see Main#startedSession.
        step("save the session", () -> {
            Main mainApp = app.get();
            if (mainApp != null) {
                mainApp.startedSession().ifPresent(ExitSteps::save);
            }
        });
    }

    private static void save(SessionStore session) {
        session.saveSession();
        DebugLogger.getInstance().debug("Main", "Session saved on shutdown");
    }

    /**
     * Runs one step, absorbing anything it throws.
     *
     * @param what a short description of the step, for the line that reports its failure
     * @param step the step to run
     */
    static void step(String what, Runnable step) {
        try {
            step.run();
        } catch (Throwable t) {
            System.err.println("Could not " + what + " on exit: " + t);
        }
    }
}
