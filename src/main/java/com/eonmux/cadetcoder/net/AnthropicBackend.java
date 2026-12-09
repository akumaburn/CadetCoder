package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.TokenUsage;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.request.PromptImage;
import com.eonmux.cadetcoder.logging.CadetLogger;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Anthropic Messages API backend ({@code POST {base}/messages}). Authenticates with the
 * {@code x-api-key} header plus a pinned {@code anthropic-version}, mirroring opencode's
 * anthropic connector. The system prompt is sent in the top-level {@code system} field.
 *
 * <p>Safe to use from several threads once constructed, as every backend is; see
 * {@link AbstractLLMBackend}.</p>
 */
public final class AnthropicBackend extends AbstractLLMBackend {

    private static final CadetLogger LOG = CadetLogger.getLogger(AnthropicBackend.class);
    private static final String ANTHROPIC_VERSION = "2023-06-01";

    /**
     * The connector this backend serves when no other is named.
     *
     * <p>Also the vendor whose catalogue entry describes the model whatever connector is in front of
     * it, which is what {@link RequiredOutputCeiling#forRequiredCeiling} is given so that a gateway
     * reselling Claude is not treated as a vendor nobody has published anything about.</p>
     */
    static final String DEFAULT_PROVIDER_ID = "anthropic";

    private final String apiKey;

    /**
     * How the credential is carried.
     *
     * <p>{@code x-api-key} is Anthropic's own scheme and stays the default, but this wire is not
     * only Anthropic's: a gateway can speak the Messages shape for the Claude models it resells
     * while authenticating the way the rest of its API does. Command Code declares
     * {@link AuthScheme#BEARER} and routes {@code claude-*} here, so the hardcoded header sent that
     * gateway a credential under a name it does not read -- for those models only, while the rest
     * of the same connector worked. The connector already knows the answer; it just was not asked
     * on this wire.</p>
     */
    private final AuthScheme authScheme;

    /**
     * Extra headers the connector requires on every request; empty for the Anthropic API itself.
     *
     * <p>A gateway can require them -- Command Code reads {@code x-cmd-zdr} to decide whether it may
     * retain the request. They were accepted by the OpenAI-compatible backend and silently dropped
     * here, so a header meant to hold a provider to a promise was simply not sent on this wire, and
     * nothing said so.</p>
     */
    private final Map<String, String> extraHeaders;

    /**
     * Extra body fields the connector requires on every request; empty for Anthropic itself.
     *
     * <p>Carried for the same reason as the headers. A provider that reads its data-retention
     * control from the body rather than a header would otherwise have that control apply to
     * whichever of its models happened to answer on the other wire, which is the defect above
     * wearing different clothes. Merged after the fields this backend builds, so a connector cannot
     * redefine the model, the messages or the sampling settings through it.</p>
     */
    private final Map<String, Object> extraBody;

    /** Where the system prompt's shared opening ends, and the ceiling to send when none is asked. */
    private final WireKnowledge wire;

    private final boolean available;

    /**
     * @param settings the model; the base URL, Anthropic's own when none is given; the credential;
     *                 how it is carried, {@link AuthScheme#X_API_KEY} unless the connector names
     *                 another; the headers and body fields the connector requires; the wire's
     *                 knowledge; and the connector this backend is serving
     *
     *                 <p>The connector is not always {@code anthropic}, which is the default when
     *                 none is named. A gateway can require the Anthropic Messages shape for the
     *                 Anthropic models it resells while being a different provider entirely, and
     *                 the id is what every failure message names and what the prompt cache policy
     *                 is keyed on. Fixed at {@code anthropic}, a gateway rejecting a model told the
     *                 user to check the API key of a provider they may never have configured, and
     *                 a cache rejection from the gateway latched the real Anthropic connector into
     *                 sending no cache breakpoints.</p>
     */
    public AnthropicBackend(BackendSettings settings) {
        super(settings.model(), normalize(settings.baseUrl()), settings.providerIdOr(DEFAULT_PROVIDER_ID),
              settings.link());
        this.apiKey       = settings.apiKey();
        this.authScheme   = settings.authSchemeOr(AuthScheme.X_API_KEY);
        this.extraHeaders = settings.headers();
        this.extraBody    = settings.body();
        this.wire         = settings.wire();
        String endpoint   = getApiEndpoint();
        this.available    = endpoint != null && !endpoint.isEmpty()
                && apiKey != null && !apiKey.isEmpty();
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    /**
     * The image types the Messages API takes in an {@code image} block.
     *
     * <p>The four Anthropic documents for vision. An animation is read as its first frame.</p>
     *
     * @return PNG, JPEG, GIF and WebP
     */
    @Override
    public Set<String> imageMediaTypes() {
        return ImageMediaTypes.PNG_JPEG_GIF_WEBP;
    }

    /**
     * Asks for a completion, with cache breakpoints when the prompt is worth caching.
     *
     * @throws LLMException when the provider does not yield a completion
     */
    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        CompletionParameters settings = CompletionParameters.read(parameters, 0.7f, 60);
        boolean cacheable = wire.caching().shouldMark(providerId(), getModelName(),
                                                      PromptCachePolicy.promptChars(promptData));
        CacheBreakpoints marks = cacheable ? CacheBreakpoints.PLACED : CacheBreakpoints.NONE;
        HttpResponse<String> response = send(promptData, settings, marks);

        // A model that does not support cache breakpoints rejects the request outright. Caching is an
        // optimisation, never a requirement, so drop the markers and try once more rather than
        // failing a request that would otherwise have worked.
        if (response.statusCode() == 400 && cacheable
                && PromptCachePolicy.looksLikeCacheRejection(response.body())) {
            wire.caching().disableFor(providerId(), getModelName());
            response = send(promptData, settings, CacheBreakpoints.NONE);
        }

        if (response.statusCode() != 200) {
            // Typed failure instead of completion text: see OpenAICompatibleBackend for the rationale.
            LLMException failure = LLMErrorMapper.fromResponse(
                    ProviderExchange.to(providerId(), getModelName(), getApiEndpoint() + "/messages"),
                    response, clock().instant());
            LOG.error("AnthropicBackend: " + failure.getMessage());
            throw failure;
        }
        return extractContent(response.body());
    }

    /** Builds and sends one Messages request. */
    private HttpResponse<String> send(PromptData promptData, CompletionParameters settings,
                                      CacheBreakpoints marks) {
        String json = ProviderJson.request(
                buildBody(promptData, settings.temperature(), settings.maxTokens(), marks));
        HttpRequest.Builder builder = HttpRequests.to(URI.create(getApiEndpoint() + "/messages"))
                .timeout(Duration.ofSeconds(settings.timeoutSeconds()))
                .header("Content-Type", "application/json")
                .header("anthropic-version", ANTHROPIC_VERSION);
        AuthHeaders.apply(builder, authScheme, apiKey);
        for (Map.Entry<String, String> header : extraHeaders.entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }
        HttpRequest request = builder.POST(HttpRequest.BodyPublishers.ofString(json)).build();

        LOG.info("Sending request to Anthropic Messages API (model: " + getModelName() + ")");
        return sendWithRetry(request);
    }

    /**
     * Builds the Messages request body.
     *
     * <p>With breakpoints, {@code system} and the user message are written as content BLOCK ARRAYS
     * rather than plain strings so each can carry a {@code cache_control} marker. Both spellings are
     * valid Anthropic input; the array form is required only because a marker has nowhere to live on
     * a bare string.</p>
     *
     * <p>Two breakpoints, or three when the system prompt opens with the shared opening; see
     * {@link #markedSystem}. Anthropic's limit is four. The system block is the large stable
     * prefix that never changes within a run. The user block is the end of the conversation so far:
     * marking it writes the whole prompt into the cache, so the NEXT turn -- which appends to it --
     * reads everything sent this turn from cache and pays only for what it added. That is the moving
     * breakpoint pattern, and it is why the append-only prompt in {@code IterativeExecutor} matters.</p>
     *
     * <p>An image makes the user content a block array whether or not there are breakpoints,
     * because a block is the only place an image can go; see {@link #userContent}.</p>
     *
     * @param promptData  the prompt, images included; a missing user prompt is sent as empty
     * @param temperature asked-for randomness
     * @param maxTokens   the output ceiling, or {@link OutputBudget#UNLIMITED} for the model's own
     * @param marks       whether to place the {@code cache_control} breakpoints
     * @return the request body, ready to serialize
     */
    Map<String, Object> buildBody(PromptData promptData, float temperature, int maxTokens,
                                  CacheBreakpoints marks) {
        boolean marked = marks == CacheBreakpoints.PLACED;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", getModelName());
        body.put("max_tokens", ceiling(maxTokens));
        body.put("temperature", temperature);

        String system = promptData.getSystemPrompt();
        if (system != null && !system.isEmpty()) {
            body.put("system", marked ? markedSystem(system) : system);
        }

        Map<String, Object> userMsg = new LinkedHashMap<>();
        userMsg.put("role", "user");
        userMsg.put("content", userContent(promptData, marks));
        body.put("messages", List.of(userMsg));
        body.putAll(extraBody);
        return body;
    }

    /**
     * The {@code max_tokens} to send.
     *
     * <p>Required by Anthropic, so "no limit" cannot be expressed here and a number is chosen for
     * the caller. The model's own published ceiling is that number: it is the most the model will
     * produce anyway, and anything above it is refused with a 400. Asked for with the vendor named,
     * because this wire is not only Anthropic's and a reselling gateway is not in the catalog under
     * its own id -- see {@link RequiredOutputCeiling}.</p>
     */
    private int ceiling(int maxTokens) {
        return OutputBudget.isLimited(maxTokens)
                ? maxTokens
                : wire.ceilings().forRequiredCeiling(providerId(), getModelName(), DEFAULT_PROVIDER_ID);
    }

    /**
     * The user message's content: the bare text, or blocks when there are pictures or breakpoints.
     *
     * <p>The image blocks come first: Anthropic's own guidance is that a model reads an image better
     * when the question about it follows.</p>
     *
     * <h2>A picture with nothing typed after it</h2>
     *
     * <p>Dropping a screenshot on an empty prompt line is a request in its own right, and this API
     * rejects a text block whose text is empty -- so the one request made entirely of pictures was
     * the one request that could not be sent. The block is omitted instead, and when there are
     * breakpoints to place the last image carries the marker, which is a place Anthropic accepts
     * {@code cache_control} and which keeps the pictures inside the cached prefix rather than
     * leaving the most expensive part of the request outside it.</p>
     */
    private static Object userContent(PromptData promptData, CacheBreakpoints marks) {
        boolean           marked = marks == CacheBreakpoints.PLACED;
        String            user   = promptData.getUserPrompt() != null ? promptData.getUserPrompt() : "";
        List<PromptImage> images = promptData.getImages();
        if (images == null || images.isEmpty()) {
            return marked ? List.of(marked(textBlock(user))) : user;
        }
        List<Map<String, Object>> content = new ArrayList<>();
        for (PromptImage image : images) {
            content.add(imageBlock(image));
        }
        if (!user.isEmpty()) {
            content.add(marked ? marked(textBlock(user)) : textBlock(user));
        } else if (marked) {
            content.set(content.size() - 1, marked(content.get(content.size() - 1)));
        }
        return content;
    }

    /**
     * The system prompt as marked blocks.
     *
     * <p>One block, or two when the prompt opens with the opening every loop shares: a marker at
     * its end lets a request from another loop read it from the cache. With the marker at the end
     * of the user block, that is three of the four Anthropic permits.</p>
     *
     * @param system the system prompt
     * @return its blocks, each carrying a breakpoint
     */
    private List<Map<String, Object>> markedSystem(String system) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (String part : wire.opening().split(system)) {
            blocks.add(marked(textBlock(part)));
        }
        return blocks;
    }

    /**
     * An image content block.
     *
     * <p>Base64 rather than a URL: the file is on this machine, and the {@code url} source would
     * have Anthropic fetch something it cannot reach.</p>
     */
    private static Map<String, Object> imageBlock(PromptImage image) {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("type", "base64");
        source.put("media_type", image.mediaType());
        source.put("data", image.base64());
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("type", "image");
        block.put("source", source);
        return block;
    }

    /**
     * The same block with an ephemeral cache breakpoint on it.
     *
     * @param block a content block
     * @return a copy of it carrying {@code cache_control}
     */
    private static Map<String, Object> marked(Map<String, Object> block) {
        Map<String, Object> copy = new LinkedHashMap<>(block);
        copy.put("cache_control", Map.of("type", "ephemeral"));
        return copy;
    }

    /** A text content block. */
    private static Map<String, Object> textBlock(String text) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("type", "text");
        block.put("text", text);
        return block;
    }

    private String extractContent(String responseBody) {
        ProviderExchange exchange = ProviderExchange.to(providerId(), getModelName(), getApiEndpoint());
        Map<String, Object> result = ProviderJson.reply(responseBody, exchange, AnthropicBackend.class);
        // The provider's own token counts, so what a session cost is reported rather
        // than estimated. Absent for providers that report none; see TokenUsage.
        ReportedUsage.report(TokenUsage.from(result).orElse(null));
        return AnthropicReply.textOf(result, exchange);
    }

    private static String normalize(String baseUrl) {
        String url = (baseUrl == null || baseUrl.isBlank()) ? "https://api.anthropic.com/v1" : baseUrl;
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
