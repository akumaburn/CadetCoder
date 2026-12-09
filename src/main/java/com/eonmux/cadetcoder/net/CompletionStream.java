package com.eonmux.cadetcoder.net;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * One Chat Completions request sent as a server-sent-event stream, read as it arrives.
 *
 * <h2>Why this exists</h2>
 *
 * <p>A completion sent without {@code stream} is one blocking read: nothing comes back until the
 * provider has generated the whole reply, and a reasoning model spends most of its turn thinking
 * before it writes. Measured on a real run, that was a fifty-second hole after every command with
 * nothing on the screen to say the model was even alive. Streaming splits that hole into the
 * deltas it is made of: the thinking arrives while it is thought, and a stalled request is visible
 * as a stream that stops moving rather than as silence.</p>
 *
 * <h2>What a provider may answer with</h2>
 *
 * <p>Three shapes, all handled here, because the wire is not under our control:</p>
 *
 * <ul>
 *   <li>An event stream ({@code text/event-stream}): {@code data:} lines, each a Chat Completions
 *   chunk carrying a {@code delta}, ending at {@code data: [DONE]}. This is the asked-for shape.</li>
 *   <li>Plain JSON: a proxy or a smaller server that ignores {@code stream} and answers with the
 *   ordinary single-body completion. Reported back to the caller as {@link Result#plainBody}, and
 *   the caller parses it exactly as it always has.</li>
 *   <li>An error: a non-200 status, or a 200 whose stream carries the provider's error object.
 *   Both are raised on the typed failure channel, like the blocking send's failures are.</li>
 * </ul>
 *
 * <h2>The deadline</h2>
 *
 * <p>A blocking {@code read()} on the body cannot be timed out directly, so a {@link BodyWatch}
 * runs beside every read of the body -- the stream, a plain completion, and an error report alike
 * -- and closes it when the whole-exchange deadline passes or the reading thread is interrupted.
 * Closing the socket unblocks the read, which surfaces as the ordinary transport failure the retry
 * loop already knows how to classify, or as a stop when it was the user's.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread; each call reads on the calling
 * thread.</p>
 */
final class CompletionStream {

    /** Byte ceiling for a plain (non-streamed) body, which is read whole when it is not a stream. */
    private static final long PLAIN_BODY_LIMIT_BYTES = 64L * 1024 * 1024;

    /** Byte ceiling for an error body, read only to report it; whatever arrives is enough of it. */
    private static final long ERROR_BODY_LIMIT_BYTES = 1024L * 1024;

    private CompletionStream() {
    }

    /**
     * What one streamed request produced: either the assembled stream, or the plain body of a
     * provider that answered with an ordinary completion instead.
     *
     * @param plainBody the plain body, or {@code null} when the answer was an event stream
     * @param content   the streamed reply, or {@code null} for a plain body
     * @param reasoning the streamed reasoning, or {@code null} for a plain body
     */
    record Result(String plainBody, String content, String reasoning) {

        static Result streamed(String content, String reasoning) {
            return new Result(null, content, reasoning);
        }

        static Result plain(String body) {
            return new Result(body, null, null);
        }

        /** @return whether the provider answered with the event stream that was asked for */
        boolean eventStream() {
            return plainBody == null;
        }
    }

    /**
     * One request to send.
     *
     * @param client               the shared client
     * @param request              the request, whose body must ask for a stream
     * @param target               who is asked, for the typed failures
     * @param headerTimeoutSeconds how long to wait for the response headers
     * @param clock                what the wait a provider asks for until a stated date is
     *                             measured from
     */
    record Call(HttpClient client, HttpRequest request, ProviderExchange target,
                int headerTimeoutSeconds, Clock clock) {
    }

    /** Told about each reasoning delta as it comes off the wire, for the live display. */
    interface Listener {
        void reasoningDelta(String delta);
    }

    /**
     * Sends a request and reads what comes back.
     *
     * @param call            the request and who it is for
     * @param deadlineSeconds ceiling for the whole exchange, body included
     * @param listener        told about reasoning deltas; may be {@code null}
     * @return what the provider produced
     * @throws LLMException on any failure, typed as the blocking send types it, and of kind
     *                      {@link LLMException.Kind#STOPPED} when the reading thread is interrupted
     */
    static Result send(Call call, int deadlineSeconds, Listener listener) {
        ProviderExchange          target   = call.target();
        HttpResponse<InputStream> response = awaitHeaders(call);
        if (response.statusCode() != 200) {
            String body = errorBody(response.body(), deadlineSeconds);
            throw LLMErrorMapper.fromStatus(target, response.statusCode(), body,
                                            RetryAfter.from(response.headers(),
                                                            call.clock().instant()));
        }
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        if (!contentType.toLowerCase(Locale.ROOT).contains("text/event-stream")) {
            // Not a stream, though one was asked for: a proxy that ignores the parameter. The
            // body is an ordinary completion, and the caller's own parser reads it unchanged.
            return Result.plain(plainBody(response.body(), contentType, target, deadlineSeconds));
        }
        return readStream(response.body(), target, deadlineSeconds, listener);
    }

    /** Sends the request and waits, for no longer than the call allows, for the headers. */
    private static HttpResponse<InputStream> awaitHeaders(Call call) {
        ProviderExchange target  = call.target();
        int              seconds = Math.max(1, call.headerTimeoutSeconds());
        CompletableFuture<HttpResponse<InputStream>> inFlight =
                call.client().sendAsync(call.request(), HttpResponse.BodyHandlers.ofInputStream());
        try {
            return inFlight.get(seconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            inFlight.cancel(true);
            throw unreachable(target, new IOException("No response headers within " + seconds + "s", e));
        } catch (InterruptedException e) {
            inFlight.cancel(true);
            Thread.currentThread().interrupt();
            throw stopped(target, e);
        } catch (ExecutionException e) {
            inFlight.cancel(true);
            // Wrapped, not rethrown raw: the retry loop in the backend classifies failures by
            // type, and a connection refused is exactly as retryable coming from a streamed
            // request as from a plain one.
            throw unreachable(target, failureIn(e));
        }
    }

    /** What actually went wrong inside a failed send: its cause, or the failure itself without one. */
    private static Throwable failureIn(ExecutionException e) {
        return e.getCause() == null ? e : e.getCause();
    }

    /** Reads a plain completion whole, under the same watch a stream is read under. */
    private static String plainBody(InputStream raw, String contentType, ProviderExchange target,
                                    int deadlineSeconds) {
        StringBuilder body = new StringBuilder();
        try (InputStream in = raw; BodyWatch watch = BodyWatch.over(in, deadlineSeconds)) {
            readPlain(in, contentType, body, new Reading(target, watch, "body"));
        } catch (IOException ignored) {
            // Only closing the body fails here, once it has been read: readPlain reports its own.
        }
        return body.toString();
    }

    private static void readPlain(InputStream raw, String contentType, StringBuilder into,
                                  Reading reading) {
        try {
            BoundedBody.readInto(raw, BoundedBody.charsetOf(contentType), PLAIN_BODY_LIMIT_BYTES, into);
        } catch (InterruptedIOException e) {
            throw stopped(reading.target(), e);
        } catch (IOException e) {
            throw reading.failed(e);
        }
    }

    /** Reads one event stream to its end, telling the listener about reasoning as it arrives. */
    private static Result readStream(InputStream raw, ProviderExchange target, int deadlineSeconds,
                                     Listener listener) {
        StreamedReply reply = new StreamedReply(target, listener);
        try (InputStream in = raw; BodyWatch watch = BodyWatch.over(in, deadlineSeconds)) {
            readLines(in, reply, new Reading(target, watch, "stream"));
        } catch (IOException ignored) {
            // Only closing the stream fails here, once it has been read: readLines reports its own.
        }
        return reply.result();
    }

    private static void readLines(InputStream raw, StreamedReply reply, Reading reading) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            boolean done = false;
            String  line;
            while (!done && (line = in.readLine()) != null) {
                if (Thread.currentThread().isInterrupted()) {
                    throw stopped(reading.target(), new InterruptedIOException("stream interrupted"));
                }
                done = reply.accept(line);
            }
        } catch (InterruptedIOException e) {
            throw stopped(reading.target(), e);
        } catch (IOException e) {
            throw reading.failed(e);
        }
    }

    /** Reads a body for an error report; whatever arrives is more than enough of it. */
    private static String errorBody(InputStream raw, int deadlineSeconds) {
        StringBuilder out = new StringBuilder();
        try (InputStream in = raw; BodyWatch ignored = BodyWatch.over(in, deadlineSeconds)) {
            BoundedBody.readInto(in, StandardCharsets.UTF_8, ERROR_BODY_LIMIT_BYTES, out);
        } catch (IOException unreadable) {
            // The status already says what failed; a body that cannot be read adds nothing to it.
            return "";
        }
        return out.toString();
    }

    private static LLMException unreachable(ProviderExchange target, Throwable cause) {
        return new LLMTransportException(target.provider(), target.model(), target.endpoint(), cause);
    }

    private static LLMException stopped(ProviderExchange target, Throwable cause) {
        return LLMException.stopped(target.provider(), target.model(), target.endpoint(), cause);
    }

    /**
     * One body being read under its watch, and what to say when the read fails.
     *
     * @param target who answered
     * @param watch  the watch over the read
     * @param noun   what is being read, "body" or "stream", for the failure that names it
     */
    private record Reading(ProviderExchange target, BodyWatch watch, String noun) {

        /**
         * Why the read failed. The watch closes the body under the reader on a deadline or a stop,
         * and the two are told apart the way the blocking send tells them apart: by whose
         * interruption it was.
         */
        LLMException failed(IOException e) {
            if (Thread.currentThread().isInterrupted()) {
                return stopped(target, e);
            }
            if (watch.expired()) {
                String what = Character.toUpperCase(noun.charAt(0)) + noun.substring(1);
                return unreachable(target, new IOException(
                        what + " did not finish within " + watch.seconds() + "s; headers arrived but the "
                                + noun + " stopped", e));
            }
            return unreachable(target, e);
        }
    }
}
