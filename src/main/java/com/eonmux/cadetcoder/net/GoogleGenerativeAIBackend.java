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
 * Google Generative AI (Gemini) backend
 * ({@code POST {base}/models/{model}:generateContent}). Authenticates with the
 * {@code x-goog-api-key} header by default, mirroring opencode's google connector; a gateway
 * serving Gemini under its own scheme asks with {@link AuthScheme} and is answered with that.
 * The system prompt is sent via {@code systemInstruction}.
 *
 * <p>Safe to use from several threads once constructed, as every backend is; see
 * {@link AbstractLLMBackend}.</p>
 */
public final class GoogleGenerativeAIBackend extends AbstractLLMBackend {

    private static final CadetLogger LOG = CadetLogger.getLogger(GoogleGenerativeAIBackend.class);

    /**
     * The vendor this wire belongs to, which every failure it maps from a response names, and the
     * provider id when the connector names none.
     */
    private static final String PROVIDER_ID = "google";

    private final String              apiKey;
    private final AuthScheme          authScheme;
    private final Map<String, String> extraHeaders;
    private final boolean             available;

    /**
     * Builds a Gemini backend that authenticates the way its connector asks and carries the
     * connector's headers.
     *
     * <p>Google's own API reads the key from {@code x-goog-api-key}, but this wire is not only
     * Google's: OpenCode's gateways serve their Gemini families on a Google-shaped endpoint and
     * read the credential as a bearer token there, while the conversation's session headers --
     * which their Go gateway refuses a request without -- have to ride along. A connector that
     * declares neither scheme nor headers gets Google's own defaults.</p>
     *
     * @param settings the model; the base URL, Google's own when none is given; the credential;
     *                 how it is carried, Google's own scheme unless the connector names another;
     *                 the connector's headers, applied as given; and the connector this backend is
     *                 serving, {@code google} when none is named
     */
    public GoogleGenerativeAIBackend(BackendSettings settings) {
        super(settings.model(), normalize(settings.baseUrl()), settings.providerIdOr(PROVIDER_ID),
              settings.link());
        this.apiKey       = settings.apiKey();
        this.authScheme   = settings.authSchemeOr(AuthScheme.X_GOOG_API_KEY);
        this.extraHeaders = settings.headers();
        String endpoint   = getApiEndpoint();
        this.available    = endpoint != null && !endpoint.isEmpty()
                && apiKey != null && !apiKey.isEmpty();
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    /**
     * Asks for a completion.
     *
     * @throws LLMException when the provider does not yield a completion
     */
    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        CompletionParameters settings = CompletionParameters.read(parameters, 0.7f, 60);
        String url = getApiEndpoint() + "/models/" + getModelName() + ":generateContent";
        HttpRequest.Builder builder = HttpRequests.to(URI.create(url))
                .timeout(Duration.ofSeconds(settings.timeoutSeconds()))
                .header("Content-Type", "application/json");
        AuthHeaders.apply(builder, authScheme, apiKey);
        for (Map.Entry<String, String> header : extraHeaders.entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }
        String      json    = ProviderJson.request(buildBody(promptData, settings));
        HttpRequest request = builder.POST(HttpRequest.BodyPublishers.ofString(json)).build();

        LOG.info("Sending request to Google Generative AI (model: " + getModelName() + ")");
        HttpResponse<String> response = sendWithRetry(request);

        if (response.statusCode() != 200) {
            // Typed failure instead of completion text: see OpenAICompatibleBackend for the rationale.
            LLMException failure = LLMErrorMapper.fromResponse(
                    ProviderExchange.to(PROVIDER_ID, getModelName(), url), response,
                    clock().instant());
            LOG.error("GoogleGenerativeAIBackend: " + failure.getMessage());
            throw failure;
        }
        return extractContent(response.body());
    }

    /** The {@code generateContent} request body. */
    private static Map<String, Object> buildBody(PromptData promptData, CompletionParameters settings) {
        Map<String, Object> body = new LinkedHashMap<>();
        String system = promptData.getSystemPrompt();
        if (system != null && !system.isEmpty()) {
            body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", system))));
        }

        List<Map<String, Object>> contents = new ArrayList<>();
        Map<String, Object> userTurn = new LinkedHashMap<>();
        userTurn.put("role", "user");
        userTurn.put("parts", userParts(promptData));
        contents.add(userTurn);
        body.put("contents", contents);

        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", settings.temperature());
        // Optional; omitted when no ceiling was asked for.
        if (OutputBudget.isLimited(settings.maxTokens())) {
            generationConfig.put("maxOutputTokens", settings.maxTokens());
        }
        body.put("generationConfig", generationConfig);
        return body;
    }


    /**
     * The image types Gemini takes as inline data.
     *
     * <p>The one list here that is not the other three. Gemini documents no GIF and adds HEIC and
     * HEIF, the two formats an iPhone photograph arrives in. A GIF sent here is refused with the
     * whole request, so {@code ai/ImageChannel} drops it and asks the question without it.</p>
     *
     * @return PNG, JPEG, WebP, HEIC and HEIF
     */
    @Override
    public Set<String> imageMediaTypes() {
        return ImageMediaTypes.GEMINI;
    }

    /**
     * The parts of the user turn: each image, then the text.
     *
     * <p>Gemini takes an image as {@code inlineData} beside the text in the same turn, with the
     * bytes base64-encoded and the type named separately. Images come first because Google's own
     * guidance is to put the image before the text it asks about.</p>
     *
     * <p>The text part is omitted when the turn brought a picture and no words, which is what
     * dropping a screenshot on an empty prompt line produces. An empty part is not a way of saying
     * that -- {@code generateContent} rejects it -- so the one request made entirely of pictures
     * was the one that could not be sent. A turn with neither pictures nor words still sends its
     * (empty) text part, because a turn has to have at least one.</p>
     *
     * @param promptData the request
     * @return the parts, in the order they are sent
     */
    static List<Map<String, Object>> userParts(PromptData promptData) {
        List<Map<String, Object>> parts = new ArrayList<>();
        for (PromptImage image : promptData.getImages()) {
            parts.add(Map.of("inlineData", Map.of("mimeType", image.mediaType(),
                                                  "data", image.base64())));
        }
        String user = promptData.getUserPrompt();
        if (user != null && !user.isEmpty()) {
            parts.add(Map.of("text", user));
        } else if (parts.isEmpty()) {
            parts.add(Map.of("text", ""));
        }
        return parts;
    }

    private String extractContent(String responseBody) {
        ProviderExchange exchange = ProviderExchange.to(PROVIDER_ID, getModelName(), getApiEndpoint());
        Map<String, Object> result = ProviderJson.reply(responseBody, exchange,
                                                        GoogleGenerativeAIBackend.class);
        // The provider's own token counts, so what a session cost is reported rather
        // than estimated. Absent for providers that report none; see TokenUsage.
        ReportedUsage.report(TokenUsage.from(result).orElse(null));
        return GeminiReply.textOf(result, exchange);
    }

    private static String normalize(String baseUrl) {
        String url = (baseUrl == null || baseUrl.isBlank())
                ? "https://generativelanguage.googleapis.com/v1beta" : baseUrl;
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
