package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.TokenUsage;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.ui.ThinkingView;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Generic OpenAI Chat Completions backend, parameterized by base URL, auth scheme, and
 * extra headers/query params. Covers the large majority of opencode connectors that speak
 * the OpenAI protocol: OpenAI, OpenRouter, xAI, Groq, DeepSeek, Cerebras, Together,
 * Fireworks, Baseten, DeepInfra, Azure, Cloudflare, GitHub Copilot/Models, and the many
 * "openai-compatible" catalog providers.
 *
 * <p>Safe to use from several threads once constructed, as every backend is; see
 * {@link AbstractLLMBackend}.</p>
 */
public final class OpenAICompatibleBackend extends AbstractLLMBackend {

    /** System property that turns streaming off for a run, for when a provider misbehaves. */
    public static final String STREAMING_PROPERTY = "cadet.llm.streaming";

    private static final CadetLogger LOG = CadetLogger.getLogger(OpenAICompatibleBackend.class);

    /** The connector's credential, headers and query parameters, applied to every request. */
    private final ConnectorRequests   requests;

    /**
     * Request-body fields the connector requires on every request.
     *
     * <p>Where a provider puts its data-retention control in the body rather than in a header:
     * OpenRouter reads {@code provider.zdr}, OpenAI reads {@code store}. Merged last, so what the
     * connector was configured to require wins over the defaults assembled above it -- which is
     * what makes a retention setting binding rather than advisory.</p>
     */
    private final Map<String, Object> extraBody;

    /** Where the system prompt is cut when a marker goes at the end of its shared opening. */
    private final SystemPromptOpening opening;
    /** Which models refused a cache marker, shared with every wire of the run. */
    private final PromptCachePolicy   caching;
    /** Which models refused to stream, shared with every wire of the run. */
    private final StreamRefusals      streaming;
    private final boolean             available;

    /**
     * @param settings the model; the base URL, whose trailing slash is dropped; the credential,
     *                 which may be null when the scheme needs none, and its source when it is
     *                 re-read per request; the auth scheme, a bearer token unless another is named;
     *                 the headers, query parameters and body fields the connector requires; the
     *                 connector id, the endpoint host when none is named; and the wire's knowledge
     */
    public OpenAICompatibleBackend(BackendSettings settings) {
        super(settings.model(), stripTrailingSlash(settings.baseUrl()), settings.providerIdOr(null),
              settings.link());
        this.extraBody = settings.body();
        this.opening   = settings.wire().opening();
        this.caching   = settings.wire().caching();
        this.streaming = settings.wire().streaming();
        this.requests  = new ConnectorRequests(settings);
        // Available if we have an endpoint and (no auth needed, or a key/credentials present).
        String  apiKey        = settings.apiKey();
        String  endpoint      = getApiEndpoint();
        boolean hasEndpoint   = endpoint != null && !endpoint.isEmpty();
        boolean authSatisfied = requests.authScheme() == AuthScheme.NONE
                || (apiKey != null && !apiKey.isEmpty());
        this.available = hasEndpoint && authSatisfied;
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    /**
     * The image types the Chat Completions API takes in an {@code image_url} part.
     *
     * <p>Every connector on this wire speaks the Chat Completions API, so the list is the one
     * that API documents. A provider behind it that takes fewer answers for itself; a picture
     * it will not read is caught by the catalogue in {@code ai/ImageChannel}.</p>
     *
     * @return PNG, JPEG, GIF and WebP
     */
    @Override
    public Set<String> imageMediaTypes() {
        return ImageMediaTypes.PNG_JPEG_GIF_WEBP;
    }

    /**
     * Asks for a completion, streamed when the provider takes a stream.
     *
     * <p>The stream is asked for first, because it is what makes a reasoning model's turn
     * watchable: its thinking arrives while it is thought instead of after the whole reply is
     * generated. A provider that answers the request with a plain completion instead of an event
     * stream is handled inside the streaming path, and one that refuses the parameter outright is
     * remembered and never asked again -- see {@link StreamRefusals}.</p>
     *
     * @throws LLMException when the provider does not yield a completion
     */
    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        CompletionParameters settings = CompletionParameters.read(parameters, 0.7f, 60);
        String               url      = requests.address(getApiEndpoint() + "/chat/completions");
        InlineCacheMarker    marker   = inlineCacheMarker(PromptCachePolicy.promptChars(promptData));

        if (streaming.mayAsk(providerId(), getModelName())) {
            Optional<String> streamed = completeStreamingUnlessRefused(url, promptData, settings, marker);
            if (streamed.isPresent()) {
                return streamed.get();
            }
        }
        return completeBlocking(url, promptData, settings, marker);
    }

    /**
     * The streamed completion, or empty when the provider rejected the request and the blocking
     * one should be asked instead.
     *
     * <p>Any 400 falls back to the blocking request, which owns the cache-marker retry and can
     * answer a plain rejection exactly as it always has.</p>
     */
    private Optional<String> completeStreamingUnlessRefused(String url, PromptData promptData,
                                                            CompletionParameters settings,
                                                            InlineCacheMarker marker) {
        try {
            return Optional.of(completeStreaming(url, promptData, settings, marker));
        } catch (LLMBadRequestException rejected) {
            streaming.noteRejection(providerId(), getModelName(), marker, rejected);
            return Optional.empty();
        }
    }

    /** The blocking completion, asked once more without cache markers when they are refused. */
    private String completeBlocking(String url, PromptData promptData, CompletionParameters settings,
                                    InlineCacheMarker marker) {
        HttpResponse<String> response = send(url, promptData, settings, marker);

        if (response.statusCode() == 400 && marker != InlineCacheMarker.NONE
                && PromptCachePolicy.looksLikeCacheRejection(response.body())) {
            caching.disableFor(providerId(), getModelName());
            response = send(url, promptData, settings, InlineCacheMarker.NONE);
        }

        if (response.statusCode() != 200) {
            // A failed provider call is not a completion: raise it on the typed failure channel so
            // callers cannot mistake it for the model's answer. Only a short, redacted excerpt of
            // the body reaches the message; the full body stays in the log.
            LLMException failure = LLMErrorMapper.fromResponse(
                    ProviderExchange.to(providerId(), getModelName(), url), response,
                    clock().instant());
            LOG.error("OpenAICompatibleBackend: " + failure.getMessage());
            throw failure;
        }
        return extractContent(response.body(), url);
    }

    /**
     * Sends the request as a stream, retrying the failures a retry would help.
     *
     * <p>The blocking send retries inside {@code sendWithRetry}; a streamed request does its own
     * sending, so it carries the same policy here, against the same {@link RetryPolicy}: a gateway
     * that hiccups mid-morning is retried away whether it hiccuped before the headers or in the
     * middle of the stream. The wait between attempts ends at once when the user stops the run.</p>
     */
    private String completeStreaming(String url, PromptData promptData, CompletionParameters settings,
                                     InlineCacheMarker marker) {
        RetryPolicy policy = RetryPolicy.fromSystemProperties();
        for (int attempt = 1; ; attempt = attempt == Integer.MAX_VALUE ? attempt : attempt + 1) {
            try {
                return sendStreamedOnce(url, promptData, settings, marker);
            } catch (LLMException e) {
                if (!policy.shouldRetry(e, attempt)) {
                    throw e;
                }
                long delay = policy.delayMillis(attempt, e.getRetryAfter());
                LOG.info("Streamed request failed (" + e.getClass().getSimpleName() + "), retrying in "
                         + delay + "ms (attempt " + attempt + ")");
                pauseBeforeRetry(delay, url);
            }
        }
    }

    /** One streamed request, start to finish. */
    private String sendStreamedOnce(String url, PromptData promptData, CompletionParameters settings,
                                    InlineCacheMarker marker) {
        Map<String, Object> body = buildBody(promptData, settings.temperature(), settings.maxTokens(),
                                             marker);
        body.put("stream", Boolean.TRUE);
        Map<String, Object> streamOptions = new LinkedHashMap<>();
        streamOptions.put("include_usage", Boolean.TRUE);
        body.put("stream_options", streamOptions);

        HttpRequest request = requests.post(url, ProviderJson.request(body), settings.timeoutSeconds());
        LOG.info("Sending streamed request to OpenAI-compatible endpoint: " + url
                 + " (model: " + getModelName() + ")");
        ProviderExchange exchange = ProviderExchange.to(providerId(), getModelName(), url);
        CompletionStream.Result result = CompletionStream.send(
                new CompletionStream.Call(transport(), request, exchange, settings.timeoutSeconds(),
                                          clock()),
                responseDeadlineSeconds(), ThinkingView::liveDelta);
        return result.eventStream()
               ? ChatCompletionReply.streamed(result, exchange)
               : extractContent(ChatCompletionReply.intactBody(result.plainBody(), exchange), url);
    }

    /**
     * Builds the Chat Completions request body, marked the way this provider takes it.
     *
     * <p>Separate from sending it, so what goes on the wire can be asserted without reaching a
     * provider, the way {@code AnthropicBackend} and {@code AmazonBedrockBackend} already are.</p>
     *
     * @param promptData  the prompt
     * @param temperature asked-for randomness
     * @param maxTokens   the output ceiling, or {@link OutputBudget#UNLIMITED} for none
     * @param marker      how to mark the cacheable prefixes
     * @return the request body, ready to serialize
     */
    Map<String, Object> buildBody(PromptData promptData, float temperature, int maxTokens,
                                  InlineCacheMarker marker) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", getModelName());
        body.put("temperature", temperature);
        // Omitted when no ceiling was asked for. The field is optional on this wire, and left out
        // the provider falls back to what the model can actually produce -- a better number than
        // any this tool could guess. See OutputBudget.
        if (OutputBudget.isLimited(maxTokens)) {
            body.put("max_tokens", maxTokens);
        }
        body.put("messages", ChatCompletionMessages.of(promptData, marker, opening));
        body.putAll(extraBody);
        return body;
    }

    /** Builds and sends one Chat Completions request. */
    private HttpResponse<String> send(String url, PromptData promptData, CompletionParameters settings,
                                      InlineCacheMarker marker) {
        Map<String, Object> body = buildBody(promptData, settings.temperature(), settings.maxTokens(),
                                             marker);
        HttpRequest request = requests.post(url, ProviderJson.request(body), settings.timeoutSeconds());

        LOG.info("Sending request to OpenAI-compatible endpoint: " + url + " (model: " + getModelName() + ")");
        return sendWithRetry(request);
    }

    /**
     * Whether this provider forwards an inline cache breakpoint.
     *
     * <p>OpenRouter proxies to Anthropic and Gemini models and documents the Anthropic
     * {@code cache_control} spelling inside content parts; for those models a breakpoint is the only
     * way to get a cache hit. OpenAI and Azure OpenAI take a breakpoint of their own on GPT-5.6 and
     * later; see {@link OpenAiCacheBreakpoints}. Every other provider on this protocol -- Groq,
     * DeepSeek, Together, Fireworks, Cerebras and the rest -- caches a shared prefix automatically,
     * and would gain nothing from an extra field while risking a rejection from a stricter
     * endpoint.</p>
     *
     * @return {@code true} when a breakpoint should be considered for this provider
     */
    boolean supportsInlineCacheBreakpoints() {
        return "openrouter".equalsIgnoreCase(providerId());
    }

    /**
     * How this request marks its cacheable prefixes.
     *
     * <p>OpenRouter takes {@code cache_control}; see {@link #supportsInlineCacheBreakpoints()}.
     * OpenAI and Azure OpenAI take an explicit breakpoint on GPT-5.6 and later; see
     * {@link OpenAiCacheBreakpoints}. Every other provider on this protocol caches a shared prefix by
     * itself, and an unfamiliar field would only risk a rejection.</p>
     *
     * @param promptChars the prompt's size, since a prompt too small to cache is not marked
     * @return the marker to use
     */
    InlineCacheMarker inlineCacheMarker(int promptChars) {
        if (!caching.shouldMark(providerId(), getModelName(), promptChars)) {
            return InlineCacheMarker.NONE;
        }
        if (supportsInlineCacheBreakpoints()) {
            return InlineCacheMarker.CACHE_CONTROL;
        }
        return OpenAiCacheBreakpoints.accepts(providerId(), getModelName())
                ? InlineCacheMarker.OPENING_BREAKPOINT
                : InlineCacheMarker.NONE;
    }

    /**
     * Builds the messages array.
     *
     * <p>Without a marker each message carries a plain string, which is the ordinary Chat
     * Completions shape. With one the content becomes a parts array so the marker has somewhere to
     * live -- both forms are valid input, the array is needed only to carry the marker. An image
     * makes it a parts array too; see {@link ChatCompletionMessages}, which is where this
     * protocol's message shape lives.</p>
     *
     * @param promptData the prompt
     * @param marker     how to mark the cacheable prefixes
     * @return the {@code messages} array
     */
    List<Map<String, Object>> buildMessages(PromptData promptData, InlineCacheMarker marker) {
        return ChatCompletionMessages.of(promptData, marker, opening);
    }

    private String extractContent(String responseBody, String url) {
        ProviderExchange    exchange = ProviderExchange.to(providerId(), getModelName(), url);
        Map<String, Object> result   = ProviderJson.reply(responseBody, exchange, OpenAICompatibleBackend.class);
        // The provider's own token counts, so what a session cost is reported rather
        // than estimated. Absent for providers that report none; see TokenUsage.
        ReportedUsage.report(TokenUsage.from(result).orElse(null));
        return ChatCompletionReply.textOf(result, exchange);
    }

    private static String stripTrailingSlash(String url) {
        if (url == null) {
            return null;
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
