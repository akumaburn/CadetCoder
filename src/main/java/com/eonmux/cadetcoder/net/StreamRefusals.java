package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.util.BoundedCache;

import java.util.Locale;

/**
 * Which providers are asked for a streamed completion, and which have refused one.
 *
 * <p>A provider that refuses the {@code stream} parameter outright refuses it on every request, so
 * the refusal is remembered for the life of the process, by provider and model, and the stream is
 * never asked of it again. A run can also turn streaming off altogether through
 * {@link OpenAICompatibleBackend#STREAMING_PROPERTY}, for when a provider misbehaves.</p>
 *
 * <h2>Who owns the memory, and what it costs</h2>
 *
 * <p>The program builds one for a run and hands it, in the {@link WireKnowledge}, to every wire it
 * builds, so a refusal one backend met is known to the next backend built for the same model. A
 * refusal is never forgotten on purpose: a provider that refuses the parameter does not start
 * taking it while the process runs. One entry is kept per pair that refused, and no more than
 * {@link #MOST_REMEMBERED}: past that the pair least recently asked about is forgotten, and costs
 * one more refused request if it is asked again.</p>
 *
 * <p>Thread-safe: the memory is a synchronized bounded set, shared by every backend of the run.</p>
 */
public final class StreamRefusals {

    /**
     * The most provider and model pairs remembered as refusing to stream.
     *
     * <p>A refusal is remembered only for a model a request actually went to, and a run sends its
     * requests to a handful of models; this bounds the memory all the same.</p>
     */
    static final int MOST_REMEMBERED = 64;

    private static final CadetLogger LOG = CadetLogger.getLogger(OpenAICompatibleBackend.class);

    /** Providers that answered a streamed request with a refusal to stream, by provider/model. */
    private final BoundedCache<String, Boolean> refused = new BoundedCache<>(MOST_REMEMBERED);

    /**
     * Whether a request to this provider should ask for a stream.
     *
     * @param provider the provider label
     * @param model    the model asked for
     * @return {@code false} when streaming is turned off, or this provider refused it before
     */
    boolean mayAsk(String provider, String model) {
        String setting = System.getProperty(OpenAICompatibleBackend.STREAMING_PROPERTY);
        boolean wanted = setting == null || !"false".equalsIgnoreCase(setting.trim());
        return wanted && !refused.contains(key(provider, model));
    }

    /**
     * Remembers a rejected stream request as a refusal to stream, when it is one.
     *
     * <p>A provider that refuses a request that carries no cache marker cannot be rejecting the
     * marker, so it is remembered as refusing the stream; with a marker set, only a reply that names
     * the stream earns the memory.</p>
     *
     * @param provider  the provider label
     * @param model     the model asked for
     * @param marker    how the rejected request marked its cacheable prefixes
     * @param rejection what the provider said
     */
    void noteRejection(String provider, String model, InlineCacheMarker marker,
                       LLMBadRequestException rejection) {
        if (marker == InlineCacheMarker.NONE || looksLikeStreamRejection(rejection.getMessage())) {
            refused.add(key(provider, model), Boolean.TRUE);
            LOG.info("Provider refused streaming; falling back to blocking requests ("
                     + key(provider, model) + ")");
        }
    }

    /**
     * Whether a bad-request reply says the stream itself was the problem, rather than the prompt
     * or a cache marker. Matched on wording, the way {@code PromptCachePolicy} matches a cache
     * rejection, because no provider names a status code for it.
     *
     * @param message the failure's message, may be null
     * @return whether it names the stream as what was refused
     */
    static boolean looksLikeStreamRejection(String message) {
        if (message == null) {
            return false;
        }
        String said = message.toLowerCase(Locale.ROOT);
        if (said.contains("stream_options")) {
            return true;
        }
        return said.contains("stream") && (said.contains("not support") || said.contains("unsupported")
                || said.contains("unknown") || said.contains("invalid")
                || said.contains("unrecognized") || said.contains("unrecognised"));
    }

    private static String key(String provider, String model) {
        return provider + "/" + model;
    }
}
