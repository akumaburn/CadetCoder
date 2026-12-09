package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.TokenUsage;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.request.PromptImage;
import com.eonmux.cadetcoder.logging.CadetLogger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Amazon Bedrock Converse API backend
 * ({@code POST https://bedrock-runtime.{region}.amazonaws.com/model/{modelId}/converse}).
 * Authenticates with a bearer API key when provided, otherwise with AWS Signature V4 using
 * the supplied credentials (mirroring opencode's amazon-bedrock connector).
 *
 * <p>Safe to use from several threads once constructed, as every backend is; see
 * {@link AbstractLLMBackend}.</p>
 */
public final class AmazonBedrockBackend extends AbstractLLMBackend {

    private static final CadetLogger LOG = CadetLogger.getLogger(AmazonBedrockBackend.class);
    private static final String SERVICE = "bedrock";
    /**
     * The vendor this wire belongs to, which its failures, its replies and its prompt cache policy
     * name, and the provider id when the connector names none.
     */
    private static final String PROVIDER_ID = "amazon-bedrock";
    /** Region used when none is configured, and the one the public endpoint is derived from. */
    private static final String DEFAULT_REGION = "us-east-1";

    private final AwsSigV4Signer.SigningScope scope;
    private final String                      bearerApiKey; // nullable
    private final AwsSigV4Signer.Credentials  credentials; // nullable
    private final SystemPromptOpening         opening;
    /** Which models refused a cache marker, shared with every wire of the run. */
    private final PromptCachePolicy           caching;
    private final boolean                     available;

    /**
     * @param settings the Bedrock model id; where to send requests, the public endpoint for the
     *                 region when blank; the AWS region the signature is computed for,
     *                 {@value #DEFAULT_REGION} when blank; a Bedrock API key, or none to sign with
     *                 the AWS credentials; the AWS credentials, or none when a bearer key is given;
     *                 the wire's knowledge; the connector this backend is serving,
     *                 {@value #PROVIDER_ID} when none is named; and the clock each signature
     *                 reads the time from
     */
    public AmazonBedrockBackend(BackendSettings settings) {
        super(settings.model(), endpointFor(settings.baseUrl(), settings.region()),
              settings.providerIdOr(PROVIDER_ID), settings.link());
        this.scope        = new AwsSigV4Signer.SigningScope(regionOrDefault(settings.region()), SERVICE);
        this.bearerApiKey = settings.apiKey();
        this.credentials  = settings.awsCredentials();
        this.opening      = settings.wire().opening();
        this.caching      = settings.wire().caching();
        this.available    = hasBearerKey() || credentials != null;
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    /**
     * Asks for a completion, with cache points when the prompt is worth caching.
     *
     * @throws LLMException when the provider does not yield a completion, or there is no credential
     *                      to send one with
     */
    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        CompletionParameters settings = CompletionParameters.read(parameters, 0.7f, 60);
        boolean cacheable = caching.shouldMark(PROVIDER_ID, getModelName(),
                                               PromptCachePolicy.promptChars(promptData));
        CacheBreakpoints marks = cacheable ? CacheBreakpoints.PLACED : CacheBreakpoints.NONE;

        URI uri = converseUri();
        HttpResponse<String> response = send(uri, promptData, settings, marks);

        // cachePoint support is per model. When Converse rejects it, drop the markers and try once
        // more: caching is an optimisation and must never be the reason a request fails.
        if (response.statusCode() == 400 && cacheable
                && PromptCachePolicy.looksLikeCacheRejection(response.body())) {
            caching.disableFor(PROVIDER_ID, getModelName());
            response = send(uri, promptData, settings, CacheBreakpoints.NONE);
        }

        if (response.statusCode() != 200) {
            // Typed failure instead of completion text: see OpenAICompatibleBackend for the rationale.
            LLMException failure = LLMErrorMapper.fromResponse(
                    ProviderExchange.to(PROVIDER_ID, getModelName(), uri.toString()), response,
                    clock().instant());
            LOG.error("AmazonBedrockBackend: " + failure.getMessage());
            throw failure;
        }
        return extractContent(response.body());
    }

    /**
     * Where Converse requests go: the configured base URL, or the region's public endpoint.
     *
     * <p>A private VPC endpoint, a gateway or a test double is reached by setting {@code baseURL}
     * for this provider -- the same option every other connector honours. It was accepted, saved
     * and reported as set, and then discarded here, so the request went to the public AWS host
     * regardless. The region is still taken separately because it is what the signature is
     * computed over, and a custom host does not tell you which region it fronts.</p>
     */
    private static String endpointFor(String baseUrl, String region) {
        if (baseUrl != null && !baseUrl.isBlank()) {
            String trimmed = baseUrl.trim();
            return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        }
        return "https://bedrock-runtime." + regionOrDefault(region) + ".amazonaws.com";
    }

    private static String regionOrDefault(String region) {
        return region != null && !region.isBlank() ? region : DEFAULT_REGION;
    }

    private boolean hasBearerKey() {
        return bearerApiKey != null && !bearerApiKey.isEmpty();
    }

    /** The Converse endpoint for the configured model. */
    private URI converseUri() {
        String path = "/model/" + URLEncoder.encode(getModelName(), StandardCharsets.UTF_8)
                .replace("+", "%20") + "/converse";
        return URI.create(getApiEndpoint() + path);
    }

    /**
     * Builds, signs and sends one Converse request.
     *
     * <p>The signature covers the payload, so a retry without cache markers must rebuild AND re-sign
     * rather than reuse the previous request.</p>
     */
    private HttpResponse<String> send(URI uri, PromptData promptData, CompletionParameters settings,
                                      CacheBreakpoints marks) {
        byte[] payload = ProviderJson.request(
                buildBody(promptData, settings.temperature(), settings.maxTokens(), marks))
                .getBytes(StandardCharsets.UTF_8);

        if (!hasBearerKey() && credentials == null) {
            // No credentials at all is an authentication failure, not a completion.
            throw new LLMAuthException(PROVIDER_ID, getModelName(), getApiEndpoint(),
                                       "set a bearer key or AWS credentials");
        }

        LOG.info("Sending request to Amazon Bedrock Converse (model: " + getModelName()
                 + ", region: " + scope.region() + ")");
        int timeout = settings.timeoutSeconds();
        return sendWithRetry(() -> signedRequest(uri, payload, timeout));
    }

    /**
     * One request, signed as of now.
     *
     * <p>Built per attempt rather than once: the signature covers the instant it was made, and AWS
     * refuses one more than a few minutes old with a 403 that no amount of retrying resolves. The
     * payload does not change between attempts, so only the signing is redone.</p>
     *
     * @param uri     the Converse endpoint
     * @param payload the serialized body, unchanged across attempts
     * @param timeout the per-attempt timeout in seconds
     * @return a request ready to send
     */
    private HttpRequest signedRequest(URI uri, byte[] payload, int timeout) {
        HttpRequest.Builder builder = HttpRequests.to(uri)
                .timeout(Duration.ofSeconds(timeout))
                .header("Content-Type", "application/json");

        if (hasBearerKey()) {
            builder.header("Authorization", "Bearer " + bearerApiKey);
        } else {
            AwsSigV4Signer.SignableRequest signable = new AwsSigV4Signer.SignableRequest(
                    "POST", uri, Map.of("content-type", "application/json"), payload);
            Map<String, String> signed =
                    AwsSigV4Signer.signedHeaders(signable, scope, credentials, clock().instant());
            signed.entrySet().stream()
                  .filter(header -> !isSetElsewhere(header.getKey()))
                  .forEach(header -> builder.header(header.getKey(), header.getValue()));
        }

        return builder.POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();
    }

    /**
     * Whether a signed header reaches the wire some other way than by being set on the builder.
     *
     * <p>{@code content-type} is set on the builder already. {@code host} is signed, as SigV4
     * requires, but {@link java.net.http.HttpClient} refuses it as a header with an
     * {@link IllegalArgumentException}: the client writes it from the URI itself, as the host with
     * the port only when the port is not the scheme's default, which is the value the signer
     * signed.</p>
     *
     * @param name the header's name, lower case
     * @return whether to leave it off the builder
     */
    private static boolean isSetElsewhere(String name) {
        return "content-type".equalsIgnoreCase(name) || "host".equalsIgnoreCase(name);
    }

    /**
     * Builds the Converse request body.
     *
     * <p>With breakpoints, a {@code {"cachePoint": {"type": "default"}}} block is appended after the
     * system text and after the user text. Converse expresses a cache breakpoint as its own block in
     * the content list rather than as a field on the preceding block, which is the only structural
     * difference from Anthropic's native API.</p>
     *
     * <p>Support is per MODEL, not per provider: Converse rejects {@code cachePoint} outright for
     * models that do not implement it, which is why the caller retries once without markers when the
     * rejection names the field.</p>
     *
     * <p>Converse carries an image as its own content block in the user message, with the format
     * named on its own and the bytes base64-encoded under {@code source.bytes}. The blocks go
     * before the text, and before any {@code cachePoint}: a breakpoint marks everything ahead of
     * it, so an image after one would be outside the part that is cached.</p>
     *
     * @param promptData  the prompt, images included
     * @param temperature sampling temperature
     * @param maxTokens   output cap, or {@link OutputBudget#UNLIMITED} for none
     * @param marks       whether to emit cachePoint blocks
     * @return the request body, ready to serialize
     */
    Map<String, Object> buildBody(PromptData promptData, float temperature, int maxTokens,
                                  CacheBreakpoints marks) {
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> userMsg = new LinkedHashMap<>();
        userMsg.put("role", "user");
        userMsg.put("content", userContent(promptData, marks));
        body.put("messages", List.of(userMsg));

        String system = promptData.getSystemPrompt();
        if (system != null && !system.isEmpty()) {
            body.put("system", systemContent(system, marks));
        }

        Map<String, Object> inferenceConfig = new LinkedHashMap<>();
        // Optional in Converse's inferenceConfig; omitted when no ceiling was asked for.
        if (OutputBudget.isLimited(maxTokens)) {
            inferenceConfig.put("maxTokens", maxTokens);
        }
        inferenceConfig.put("temperature", temperature);
        body.put("inferenceConfig", inferenceConfig);
        return body;
    }

    /** The user turn's blocks: each image, then the text, then the cache point. */
    private static List<Map<String, Object>> userContent(PromptData promptData, CacheBreakpoints marks) {
        List<Map<String, Object>> userContent = new ArrayList<>();
        List<PromptImage> images = promptData.getImages();
        if (images != null) {
            for (PromptImage image : images) {
                userContent.add(Map.of("image", Map.of(
                        "format", image.bedrockFormat(),
                        "source", Map.of("bytes", image.base64()))));
            }
        }
        // Omitted when there is nothing to say -- a picture dropped on an empty prompt line is a
        // request on its own, Converse rejects a text block with no text in it, and Map.of refuses
        // a null value outright, so this line was a NullPointerException before it was a rejection.
        String user = promptData.getUserPrompt();
        if (user != null && !user.isEmpty()) {
            userContent.add(Map.of("text", user));
        }
        if (marks == CacheBreakpoints.PLACED) {
            userContent.add(cachePoint());
        }
        return userContent;
    }

    /**
     * The system blocks. Cut where the opening every loop shares ends, when it does, so a request
     * from another loop can read that opening from the cache. Three cache points, of the four
     * allowed.
     */
    private List<Map<String, Object>> systemContent(String system, CacheBreakpoints marks) {
        if (marks != CacheBreakpoints.PLACED) {
            return List.of(Map.of("text", system));
        }
        List<Map<String, Object>> systemContent = new ArrayList<>();
        for (String part : opening.split(system)) {
            systemContent.add(Map.of("text", part));
            systemContent.add(cachePoint());
        }
        return systemContent;
    }

    /** A Converse cache breakpoint block. */
    private static Map<String, Object> cachePoint() {
        return Map.of("cachePoint", Map.of("type", "default"));
    }

    /**
     * The image types Converse takes in an image block.
     *
     * <p>The four that an image block's {@code format} accepts as values, which
     * {@link com.eonmux.cadetcoder.ai.request.PromptImage#bedrockFormat()} writes without the
     * {@code image/} part.</p>
     *
     * @return PNG, JPEG, GIF and WebP
     */
    @Override
    public Set<String> imageMediaTypes() {
        return ImageMediaTypes.PNG_JPEG_GIF_WEBP;
    }

    private String extractContent(String responseBody) {
        ProviderExchange exchange = ProviderExchange.to(PROVIDER_ID, getModelName(), getApiEndpoint());
        Map<String, Object> result = ProviderJson.reply(responseBody, exchange, AmazonBedrockBackend.class);
        // The provider's own token counts, so what a session cost is reported rather
        // than estimated. Absent for providers that report none; see TokenUsage.
        ReportedUsage.report(TokenUsage.from(result).orElse(null));
        return ConverseReply.textOf(result, exchange);
    }
}
