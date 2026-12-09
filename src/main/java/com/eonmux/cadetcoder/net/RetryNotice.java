package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.ui.OutputCapture;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;

/**
 * The line that tells the user a transient failure is being retried, and for how long.
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class RetryNotice {

    /** Named for the backend that has always written these lines, so the log reads as it did. */
    private static final CadetLogger LOG = CadetLogger.getLogger(AbstractLLMBackend.class);

    private RetryNotice() {
    }

    /**
     * Tells the user, and the log, that a failure is being retried.
     *
     * @param failure     the failure being retried
     * @param attempt     1-based number of the attempt that failed
     * @param policy      the policy deciding the retries
     * @param delayMillis how long until the next attempt
     */
    static void announce(LLMException failure, int attempt, RetryPolicy policy, long delayMillis) {
        String message = text(failure, attempt, policy, delayMillis);
        // warnToFile, not warn: CadetLogger.warn renders its own console line, so pairing it with
        // printWarning would put the same retry notice on screen twice per attempt.
        LOG.warnToFile(message);
        OutputFormatter.printWarning(message);
    }

    /**
     * The notice itself.
     *
     * @param failure     the failure being retried
     * @param attempt     1-based number of the attempt that failed
     * @param policy      the policy deciding the retries
     * @param delayMillis how long until the next attempt
     * @return the line to show
     */
    static String text(LLMException failure, int attempt, RetryPolicy policy, long delayMillis) {
        String of = policy.isUnlimited() ? "" : "/" + policy.getMaxAttempts();
        return describe(failure) + "; retrying (attempt " + (attempt + 1) + of
                + ") in " + spoken(delayMillis)
                + (policy.isUnlimited() ? howToStop() : "");
    }

    private static String describe(LLMException failure) {
        String provider = LLMException.providerLabel(failure.getProvider());
        switch (failure.getKind()) {
            case RATE_LIMITED:
                return "Rate limited by provider '" + provider + "' (HTTP 429)";
            case SERVER_ERROR:
                return "Provider '" + provider + "' returned HTTP " + failure.getStatusCode();
            case TRANSPORT:
                return describeTransport(provider, failure.getStatusCode());
            default:
                return "Provider '" + provider + "' call failed";
        }
    }

    private static String describeTransport(String provider, int statusCode) {
        if (statusCode == 200) {
            // Reached, answered, and the answer was unusable -- not the same thing as unreachable,
            // and saying so would send the user after the wrong problem.
            return "Provider '" + provider + "' returned an incomplete response";
        }
        return statusCode > 0
               ? "Request to provider '" + provider + "' timed out (HTTP " + statusCode + ")"
               : "Cannot reach provider '" + provider + "'";
    }

    /**
     * The keys that stop the run, for the surface the user is looking at.
     *
     * <p>The shell turns both keys into a stop. Outside it only Ctrl-C does, by ending the process.
     * Collected output, such as a worker's, is read after the fact, and no key stops a background
     * worker, so it carries no hint.</p>
     *
     * @return the hint, with its leading separator, or an empty string
     */
    private static String howToStop() {
        if (OutputCapture.isCapturing()) {
            return "";
        }
        return OutputRouter.getInstance().isRouting() ? "; F2 or Ctrl-C stops it"
                                                      : "; Ctrl-C stops it";
    }

    /** A wait as a person would write it: milliseconds below a second, else minutes and seconds. */
    static String spoken(long millis) {
        if (millis < 1_000L) {
            return millis + "ms";
        }
        long seconds = millis / 1_000L;
        return seconds < 60 ? seconds + "s" : (seconds / 60) + "m " + (seconds % 60) + "s";
    }
}
