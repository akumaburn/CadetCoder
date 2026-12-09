package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.RequestMetrics;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.net.LLMContextOverflowException;
import com.eonmux.cadetcoder.net.LLMEmptyResponseException;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.net.ProviderExchange;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ThinkingView;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;

/**
 * The attempts at one request, and what each one leaves behind.
 *
 * <p>Returns only what the model actually said. Any failure of the underlying call -- transport,
 * HTTP status, unusable payload, or a run of empty completions -- is raised as an
 * {@link LLMException} instead of being handed back as ordinary response text, so a caller can tell
 * "the model replied" from "the call failed".</p>
 *
 * <p>The backend retries a failure that could clear for as long as it lasts, so what reaches here
 * is a failure no retry can change, or a stop the user asked for. The one further attempt made here
 * covers a reply this layer refuses -- an empty one, or a legacy backend's {@code "Error: ..."}
 * sentinel -- and a failure without a type, which comes from client code this layer does not
 * control; once retried, an untyped failure is raised as an {@link LLMException} like the rest.</p>
 *
 * <p>Every request is measured here, at the one point all callers funnel through, so the chat
 * loop, the agent loop and every one-shot command are instrumented identically. Measuring the
 * composed prompt, not the caller's, keeps the cached/new split describing what is sent.</p>
 *
 * <p>Not thread-safe: one instance serves one request on the thread that makes it.</p>
 */
final class CompletionAttempts {

    /** How many times one request is put to the model at this layer. */
    static final int MAX_ATTEMPTS = 2;

    /**
     * Whether what the model says belongs to the session conversation, and where it is recorded
     * when it does.
     *
     * <p>Immutable.</p>
     */
    static final class Recording {

        /**
         * This tool's own bookkeeping, such as the safety gate's verdict: nobody's conversation, so
         * neither its reply nor its reasoning is shown or recorded.
         */
        static final Recording UNRECORDED = new Recording(null);

        /** Records a reply as the model's turn, or {@code null} when nothing is recorded. */
        private final Consumer<String> modelsTurns;

        private Recording(Consumer<String> modelsTurns) {
            this.modelsTurns = modelsTurns;
        }

        /**
         * The conversation's own model: its reply and its reasoning are shown and recorded.
         *
         * @param modelsTurns records a reply in the session's conversation as the model's turn
         * @return the recording
         */
        static Recording into(Consumer<String> modelsTurns) {
            return new Recording(Objects.requireNonNull(modelsTurns, "modelsTurns"));
        }

        /** @return whether the reply and its reasoning are shown and recorded */
        boolean isRecorded() {
            return modelsTurns != null;
        }

        /** @param turn the model's turn, as the conversation keeps it */
        void record(String turn) {
            if (modelsTurns != null) {
                modelsTurns.accept(turn);
            }
        }
    }

    /**
     * The model a request is put to.
     *
     * <p>Immutable.</p>
     *
     * @param client the model that answers
     * @param ratio  where what its provider counts teaches the model's token ratio, kept under the
     *               name {@link PromptSize#modelOf} gives
     */
    record Asked(AIClient client, TokenRatioFeedback ratio) {
    }

    /** Where what the provider counts teaches the model's token ratio. */
    private final TokenRatioFeedback     ratio;
    private final AIClient               asked;
    private final PromptData             request;
    private final Recording              recording;
    private final RequestMetricsRecorder metrics;

    /**
     * Whether the images the request carries will actually reach the model, asked of the client
     * rather than assumed from having attached them. A wire with nowhere to put a picture, or a
     * model that does not read one, drops them inside the client; see {@link PromptAttachments},
     * whose contract is "once delivered, not once read", and {@link ImageChannel}.
     */
    private final boolean carriesAttachment;

    /**
     * How much of the wall clock went on pauses between attempts, reported separately from the
     * attempt that answered rather than folded into it.
     */
    private long waitedMillis;

    /**
     * A legacy backend's {@code "Error: ..."} sentinel from the final attempt, kept so the failure
     * can report the real cause instead of a generic empty-response error.
     */
    private String lastBackendErrorText;

    /** What the latest attempt that threw raised, for the failure the request ends with. */
    private RuntimeException lastException;

    /**
     * @param asked     the model that answers
     * @param request   the composed request
     * @param recording whether the reply belongs to the session conversation
     * @param metrics   measures each attempt, and keeps the run's totals
     */
    CompletionAttempts(Asked asked, PromptData request, Recording recording,
                       RequestMetricsRecorder metrics) {
        this.ratio             = asked.ratio();
        this.asked             = asked.client();
        this.request           = request;
        this.recording         = recording;
        this.metrics           = metrics;
        this.carriesAttachment = request.hasImages() && this.asked.deliversImages(request);
    }

    /**
     * Whether the images the request carries reach the model, so that once it has answered the
     * turn's pictures have been delivered.
     *
     * @return whether the request shows the model its images
     */
    boolean carriesAttachment() {
        return carriesAttachment;
    }

    /**
     * Puts the request to the model until it answers or the attempts run out.
     *
     * <p>What is reported is emptied once for the request, not once per attempt. Every attempt is
     * billed to it -- a reply the provider generated and this layer then refused was paid for just
     * the same -- and clearing between them credited the request with the last attempt alone. The
     * reasoning a provider reported beside an earlier reply on this thread belongs to no reply now
     * in hand, so it goes too.</p>
     *
     * @param settings the request's settings, with the configured values filled in
     * @param failures records the cause of a request that no attempt could complete
     * @return what the model said and what saying it cost
     * @throws LLMException when no attempt produced a reply
     */
    Completion run(Map<String, Object> settings, FailureReporter failures) {
        ReportedUsage.clear();
        ThinkingView.clear();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Optional<Completion> answered = attempt(attempt, settings);
            if (answered.isPresent()) {
                return answered.get();
            }
        }
        // Nothing is left in flight by now: each attempt ends its own handle, on every way out. The
        // handle is what the elapsed-time counter in the shell reads, and one left behind is a
        // request the user watches tick for the rest of the session.
        throw reportFinalFailure(failures);
    }

    /**
     * One attempt, timed on its own so what is reported is how long the call that answered took,
     * not every attempt and pause before it.
     *
     * <p>The live span around the call fills the silent minutes a reasoning model takes: its
     * thinking streams to the display as it is thought, on the recorded path only.</p>
     *
     * @return the completion, or empty when the next attempt should be made
     */
    private Optional<Completion> attempt(int attempt, Map<String, Object> settings) {
        RequestMetricsRecorder.InFlight inFlight =
                metrics.begin(request.getSystemPrompt(), request.getUserPrompt());
        try {
            return settle(attempt, inFlight, answer(settings));
        } catch (InterruptedException ie) {
            metrics.abandon(inFlight);
            throw interrupted(ie);
        } catch (LLMContextOverflowException tooLong) {
            throw refusedForLength(inFlight, tooLong);
        } catch (LLMException le) {
            throw abandonFailed(inFlight, le);
        } catch (RuntimeException untyped) {
            // A failure without a type comes from client code this layer does not control: a
            // client that is not available, a request it cannot build, or a defect in it. It is
            // retried, then raised as an LLMException, so every caller sees one failure channel
            // and the request never stays counted as running.
            failedWith(attempt, inFlight, untyped);
            return Optional.empty();
        }
    }

    /**
     * The model's answer, with the thinking shown live while it is awaited.
     *
     * <p>Chat-template control tokens the model echoed are stripped here, so the parsing engine,
     * the harness and the session history see clean text.</p>
     */
    private String answer(Map<String, Object> settings) {
        showThinkingLive();
        try {
            return ResponseSanitizer.sanitize(asked.complete(request, settings));
        } finally {
            stopShowingThinking();
        }
    }

    private void showThinkingLive() {
        if (recording.isRecorded()) {
            ThinkingView.liveBegin();
        }
    }

    private void stopShowingThinking() {
        if (recording.isRecorded()) {
            ThinkingView.liveEnd();
        }
    }

    /**
     * Decides what one reply amounts to.
     *
     * <p>A legacy backend's {@code "Error: ..."} sentinel is a failure, anchored to the sentinel: a
     * completion's text is arbitrary, and searching it for failure wording discarded a correct
     * answer about timeouts. On the last attempt the sentinel leaves on the typed failure channel,
     * never as the model's completion.</p>
     *
     * @return the completion, or empty when the next attempt should be made
     */
    private Optional<Completion> settle(int attempt, RequestMetricsRecorder.InFlight inFlight,
                                        String response) throws InterruptedException {
        if (isErrorText(response)) {
            metrics.abandon(inFlight);
            if (attempt < MAX_ATTEMPTS) {
                retryAfter(attempt, (response.contains("timed out") ? "Request timed out"
                                                                     : "Request failed")
                                    + ", retrying...");
            } else {
                lastBackendErrorText = response;
            }
            return Optional.empty();
        }
        if (response == null || response.trim().isEmpty()) {
            metrics.abandon(inFlight);
            if (attempt < MAX_ATTEMPTS) {
                retryAfter(attempt, "Empty response received, retrying...");
            }
            return Optional.empty();
        }
        return Optional.of(answered(attempt, inFlight, response));
    }

    /**
     * Records and measures the reply that answered.
     *
     * <p>The thinking a reasoning model produced beside this reply stands above it, and the reply
     * is recorded as the model's turn, on the recorded path only: a judge's verdict and its
     * reasoning are nobody's conversation. The user's half is recorded by the command that knows
     * the actual request; at this layer the "user prompt" is the whole rendered transcript.</p>
     *
     * <p>Provider-reported counts win over the estimate whenever the backend parsed a usage block;
     * see {@link com.eonmux.cadetcoder.ai.metrics.TokenUsage} for why the arithmetic differs per
     * provider.</p>
     */
    private Completion answered(int attempt, RequestMetricsRecorder.InFlight inFlight,
                                String response) {
        if (recording.isRecorded()) {
            ThinkingView.renderAlongside(response);
            recording.record("AI: " + response);
        }
        ratio.learnFromAnswer(request);
        OptionalLong promptTokens = TokenRatioFeedback.promptTokensOfOneAttempt();
        RequestMetrics measured =
                ReportedUsage.take()
                             .map(usage -> metrics.completeWithUsage(
                                     inFlight, usage.cachedInputTokens(),
                                     usage.newInputTokens(), usage.outputTokens()))
                             .orElseGet(() -> metrics.complete(inFlight, response));
        RequestReport.printMetrics(measured, metrics);
        RequestReport.printRetryCost(attempt, waitedMillis);
        return Completion.of(response, measured, promptTokens.orElse(measured.inputTokens()));
    }

    /**
     * Ends an attempt that failed with a typed failure.
     *
     * <p>The backend already applied its own retry policy (honouring Retry-After and refusing to
     * repeat 400/401/403), so retrying here would only multiply the delay before the user sees the
     * real cause. The message is already actionable and the caller reports it, so the stack trace
     * goes to the debug log rather than the terminal.</p>
     */
    private LLMException abandonFailed(RequestMetricsRecorder.InFlight inFlight,
                                       LLMException failure) {
        DebugLogger.getInstance().error("CompletionAttempts", "AI completion failed: " + failure.getMessage(),
                                        failure);
        metrics.abandon(inFlight);
        return failure;
    }

    /**
     * Ends an attempt the provider refused for length, lowering the model's ratio to what the
     * refusal implies before it is thrown.
     */
    private LLMContextOverflowException refusedForLength(RequestMetricsRecorder.InFlight inFlight,
                                                         LLMContextOverflowException tooLong) {
        abandonFailed(inFlight, tooLong);
        ratio.learnFromRefusal(request, tooLong);
        return tooLong;
    }

    /** Ends an attempt that threw something untyped, keeping it for the final failure. */
    private void failedWith(int attempt, RequestMetricsRecorder.InFlight inFlight,
                            RuntimeException failure) {
        lastException = failure;
        metrics.abandon(inFlight);
        afterFailure(attempt, failure);
    }

    /** Says that an attempt that threw failed, and pauses before the next one when there is one. */
    private void afterFailure(int attempt, RuntimeException failure) {
        if (attempt >= MAX_ATTEMPTS) {
            OutputFormatter.printError("Request failed: " + failure.getMessage());
            return;
        }
        try {
            retryAfter(attempt, "Request failed: " + failure.getMessage() + ", retrying...");
        } catch (InterruptedException ie) {
            throw interrupted(ie);
        }
    }

    private void retryAfter(int attempt, String warning) throws InterruptedException {
        OutputFormatter.printWarning(warning);
        waitedMillis += RetryBackoff.pauseAfter(attempt);
    }

    /**
     * The failure a request leaves with once every attempt has been made.
     *
     * <p>A thrown cause is also handed to {@link FailureReporter}, which records it.</p>
     *
     * @param failures records the thrown cause
     * @return the failure to throw
     */
    private LLMException reportFinalFailure(FailureReporter failures) {
        String client = asked.getModelName();
        if (lastBackendErrorText != null) {
            return failedAfterEveryAttempt(lastBackendErrorText, null);
        }
        if (lastException != null) {
            failures.handleException(lastException);
            return failedAfterEveryAttempt(lastException.getMessage(), lastException);
        }
        return new LLMEmptyResponseException(client, null, MAX_ATTEMPTS);
    }

    /**
     * A failure of no particular kind, said of the client that was asked.
     *
     * @param cause what the last attempt ended with
     * @param thrown what it threw, or {@code null} when it answered with a failure's text
     */
    private LLMException failedAfterEveryAttempt(String cause, RuntimeException thrown) {
        return new LLMException(LLMException.Kind.UNKNOWN,
                                "AI completion failed after " + MAX_ATTEMPTS + " attempts: " + cause,
                                ProviderExchange.to(asked.getModelName(), null, null), thrown);
    }

    /**
     * The failure an interrupted request leaves with, having re-raised the interrupt.
     *
     * <h2>Why an interrupt is not a completion</h2>
     *
     * <p>Being told to stop is not something the model said. Handing back a sentence such as
     * {@code "AI completion interrupted."} would let a caller parse a control-flow event as model
     * output and carry on as though it had been answered. It leaves on the typed failure channel
     * with everything else that produced no reply, and its kind is one that is never retried.</p>
     *
     * <h2>Why the flag is set again first</h2>
     *
     * <p>Catching {@link InterruptedException} clears it. Without re-raising it, a thread that has
     * been asked to stop would block again on the next request or the next read from the terminal
     * with nothing left to say that it had been.</p>
     *
     * @param interruption what was caught
     * @return the failure to throw
     */
    private LLMException interrupted(InterruptedException interruption) {
        Thread.currentThread().interrupt();
        return LLMException.stopped(null, asked.getModelName(), null, interruption);
    }

    /**
     * Whether a completion is one of the backends' legacy {@code "Error: ..."} sentinels rather than
     * model output. Such text is never returned as a completion and never recorded in the
     * conversation history.
     *
     * @param response what the backend answered
     * @return whether it is a failure report wearing a completion's clothes
     */
    private static boolean isErrorText(String response) {
        return response != null && response.trim().startsWith("Error:");
    }
}
