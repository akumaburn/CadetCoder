package com.eonmux.cadetcoder.net;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.function.Supplier;

/**
 * The attempts at one provider request: it is sent, and sent again after each failure a retry can
 * help, until it succeeds, fails for good, or the caller stops it.
 *
 * <p>Two kinds of failure are thrown rather than returned, because there is no response worth
 * handing back: one that never arrived (IO, timeout, interruption), and one that arrived as an HTTP
 * 200 carrying no usable completion. The second is retried like any other transport failure -- see
 * {@link TransientPayload} for why a 200 can be one, and for why the decision is structural rather
 * than a scan of the body text. Any other response the policy considers terminal, a non-200 one
 * included, is returned, so the calling backend keeps its own response logging and maps the failure
 * itself through {@link LLMErrorMapper}.</p>
 *
 * <p>Holds no state between calls, so one instance may serve any number of requests from any number
 * of threads; each request is sent and waited on by the thread that asks for it.</p>
 */
final class RequestAttempts {

    /** Sends one attempt and waits for the whole response. */
    @FunctionalInterface
    interface Transport {

        /**
         * @param request the request to send
         * @return the complete response
         * @throws IOException          on transport failure, or when a deadline expires
         * @throws InterruptedException when the waiting thread is interrupted
         */
        HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException;
    }

    private final Transport        transport;
    private final ProviderExchange target;
    private final RetryPolicy      policy;

    /** What the wait a provider asks for until a stated date is measured from. */
    private final Clock            clock;

    /**
     * @param transport how one attempt is sent
     * @param target    who is asked and for which model; its endpoint names the request when the
     *                  request itself does not
     * @param policy    which failures are retried, and how long to wait between attempts
     * @param clock     what the wait a provider asks for until a stated date is measured from
     */
    RequestAttempts(Transport transport, ProviderExchange target, RetryPolicy policy, Clock clock) {
        if (transport == null || target == null || policy == null || clock == null) {
            throw new IllegalArgumentException(
                    "attempts need a transport, a target, a policy and a clock");
        }
        this.transport = transport;
        this.target    = target;
        this.policy    = policy;
        this.clock     = clock;
    }

    /**
     * Sends the request until it succeeds, fails for good, or is stopped.
     *
     * @param nextAttempt builds the request to send; called once per attempt, so a request that
     *                    must be signed afresh each time can be
     * @return the provider's response, never null
     * @throws LLMTransportException when the endpoint could not be reached, or answered without a
     *                               usable completion, on every attempt
     * @throws LLMProtocolException  when a 200 carries the provider's own error object
     * @throws LLMException          of kind {@link LLMException.Kind#STOPPED} when the caller stops it
     */
    HttpResponse<String> send(Supplier<HttpRequest> nextAttempt) {
        if (nextAttempt == null) {
            throw new IllegalArgumentException("something has to build the request");
        }
        // Saturating rather than wrapping: an unlimited policy never ends the loop, and a counter
        // that wrapped to a negative number would read as the first attempt again.
        for (int attempt = 1; ; attempt = attempt == Integer.MAX_VALUE ? attempt : attempt + 1) {
            HttpRequest request = nextAttempt.get();
            if (request == null) {
                throw new IllegalArgumentException("request must not be null");
            }
            ProviderExchange exchange = request.uri() != null ? target.at(request.uri().toString())
                                                              : target;
            Outcome outcome = attemptOnce(request, exchange);
            if (!policy.shouldRetry(outcome.failure(), attempt)) {
                return outcome.responseOrThrow();
            }
            long delay = policy.delayMillis(attempt, outcome.failure().getRetryAfter());
            RetryNotice.announce(outcome.failure(), attempt, policy, delay);
            RetryPause.pause(delay, exchange);
        }
    }

    /** Sends one attempt and judges what came back. */
    private Outcome attemptOnce(HttpRequest request, ProviderExchange exchange) {
        HttpResponse<String> response;
        try {
            response = transport.send(request);
        } catch (IOException e) {
            return Outcome.failed(new LLMTransportException(exchange.provider(), exchange.model(),
                                                            exchange.endpoint(), e));
        } catch (InterruptedException e) {
            // Never retry an interruption: the caller asked us to stop. Reported as STOPPED rather
            // than as a transport failure, which claimed the endpoint was unreachable and, being
            // retryable, offered the user's own stop back to them to try again.
            Thread.currentThread().interrupt();
            throw LLMException.stopped(exchange.provider(), exchange.model(), exchange.endpoint(), e);
        }
        return judge(response, exchange);
    }

    /** Whether a response is the answer, a failure worth another attempt, or a failure for good. */
    private Outcome judge(HttpResponse<String> response, ProviderExchange exchange) {
        if (RetryPolicy.isRetryableStatus(response.statusCode())) {
            return new Outcome(response, LLMErrorMapper.fromResponse(
                    ProviderExchange.to(exchange.provider(), exchange.model(), exchange.endpoint()),
                    response, clock.instant()));
        }
        if (response.statusCode() != 200) {
            return Outcome.answered(response);
        }
        if (TransientPayload.isTransient(response.body())) {
            // A 200 that carries no completion: see TransientPayload for why this is a transport
            // failure rather than the model answering with nothing.
            return Outcome.failed(LLMTransportException.incompleteResponse(
                    exchange, TransientPayload.describe(response.body()), null));
        }
        if (TransientPayload.carriesProviderError(response.body())) {
            // A 200 carrying the provider's own error object rather than a completion, in wording
            // no retry would help. Reported here, with what the provider actually said, because the
            // backend that parses this body next finds no choices in it and can only say so --
            // so a gateway's "this model is not enabled for your key" would reach the user as
            // "returned an unusable response". See TransientPayload.carriesProviderError.
            throw new LLMProtocolException(exchange.provider(), exchange.model(), exchange.endpoint(),
                                           TransientPayload.describe(response.body()));
        }
        return Outcome.answered(response);
    }

    /**
     * What one attempt came to: a response to hand back, a failure, or a response together with the
     * failure it stands for, which is handed back once the retries are spent.
     */
    private record Outcome(HttpResponse<String> response, LLMException failure) {

        static Outcome answered(HttpResponse<String> response) {
            return new Outcome(response, null);
        }

        static Outcome failed(LLMException failure) {
            return new Outcome(null, failure);
        }

        HttpResponse<String> responseOrThrow() {
            if (response != null) {
                return response;
            }
            throw failure;
        }
    }
}
