package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.TokenUsage;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.logging.LoggedModelRequest;
import com.eonmux.cadetcoder.logging.LoggedModelResponse;
import com.eonmux.cadetcoder.logging.ObservabilityLogger;
import com.eonmux.cadetcoder.logging.OperationOutcome;
import com.eonmux.cadetcoder.logging.ProtocolCall;
import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ThinkingView;
import com.eonmux.cadetcoder.util.Ticker;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Concrete implementation of LLMBackend for interacting with the OpenAI API.
 *
 * <p>Safe to use from several threads once constructed, as every backend is; see
 * {@link AbstractLLMBackend}.</p>
 */
public final class OpenAIBackend extends AbstractLLMBackend {

    /** Connector id this backend serves; used in failure messages. */
    private static final String PROVIDER_ID = "openai";

    /** What every log line and error from this backend is prefixed with. */
    private static final String COMPONENT = "OpenAIBackend";

    private final String              apiKey;
    private final boolean             available;
    private final CadetLogger         logger;
    private final DebugLogger         debugLogger;
    private final ObservabilityLogger observabilityLogger;
    /** What the time a request took is measured on. */
    private final Ticker              ticker;

    /**
     * @param settings the model every request names; the API's base URL, without {@code /v1}; the
     *                 bearer credential; and the client every request is sent on, with the clock
     *                 the backend reads
     * @param ticker   what the time a request took is measured on
     */
    public OpenAIBackend(BackendSettings settings, Ticker ticker) {
        super(settings.model(), settings.baseUrl(), PROVIDER_ID, settings.link());
        String apiEndpoint = settings.baseUrl();
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.apiKey = settings.apiKey();
        this.logger              = CadetLogger.getLogger(OpenAIBackend.class);
        this.debugLogger         = DebugLogger.getInstance();
        this.observabilityLogger = ObservabilityLogger.forComponent(COMPONENT);
        this.available = apiEndpoint != null && !apiEndpoint.isEmpty() && apiKey != null && !apiKey.isEmpty();
        if (available) {
            OutputFormatter.printInfo("Connected to OpenAI at " + apiEndpoint);
        }
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    /**
     * The image types the Chat Completions API takes in an {@code image_url} part.
     *
     * <p>OpenAI documents these four for vision input. Whether the model asked for reads a
     * picture varies inside the account, and {@code ai/ImageChannel} settles that separately
     * against the catalogue.</p>
     *
     * @return PNG, JPEG, GIF and WebP
     */
    @Override
    public Set<String> imageMediaTypes() {
        return ImageMediaTypes.PNG_JPEG_GIF_WEBP;
    }

    /**
     * Asks for a completion, recording the exchange in the session, debug and observability logs.
     *
     * @throws LLMException when the provider does not yield a completion
     */
    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        CompletionParameters settings = CompletionParameters.read(parameters, 0.7f, 30);
        String endpoint = getApiEndpoint() + "/v1/chat/completions";

        String json   = ProviderJson.request(buildBody(promptData, settings.temperature(), settings.maxTokens()));
        String logged = loggedBody(promptData, settings, json);

        long startTime = ticker.nanos();
        recordRequest(promptData, settings, logged);

        HttpRequest request = post(endpoint, json, settings.timeoutSeconds());
        // Log LLM request with full payload
        SessionLogger.getInstance().logLLMRequest(
                COMPONENT, new LoggedModelRequest(getModelName(), endpoint, logged, parameters));

        HttpResponse<String> response = sendWithRetry(request);
        long duration = ticker.since(startTime).toMillis();
        recordResponse(response, endpoint, duration);
        rejectUnlessAnswered(response, endpoint);
        return answerIn(response, endpoint, duration);
    }

    /** One authenticated JSON POST. */
    private HttpRequest post(String endpoint, String json, int timeoutSeconds) {
        return HttpRequests.to(URI.create(endpoint))
                           .timeout(Duration.ofSeconds(timeoutSeconds))
                           .header("Content-Type", "application/json")
                           .header("Authorization", "Bearer " + apiKey)
                           .POST(HttpRequest.BodyPublishers.ofString(json))
                           .build();
    }

    /**
     * A failed provider call is not a completion: raised on the typed failure channel so callers
     * cannot mistake it for the model's answer. The full body still reaches the log; only a short,
     * redacted excerpt reaches the user.
     */
    private void rejectUnlessAnswered(HttpResponse<String> response, String endpoint) {
        if (response.statusCode() != 200) {
            LLMException failure = LLMErrorMapper.fromResponse(
                    ProviderExchange.to(PROVIDER_ID, getModelName(), endpoint), response,
                    clock().instant());
            announceError(COMPONENT + ": " + failure.getMessage());
            throw failure;
        }
    }

    /**
     * What the log records. Identical to the body sent unless the request carries an image, in
     * which case the bytes are left out: the whole payload is redacted, measured and written to a
     * file that outlives the session, and several megabytes of base64 there is a cost with no
     * reader. See ChatCompletionMessages.
     */
    private String loggedBody(PromptData promptData, CompletionParameters settings, String sent) {
        return promptData.hasImages()
               ? ProviderJson.request(elidedBody(promptData, settings.temperature(), settings.maxTokens()))
               : sent;
    }

    /** Records the request about to be sent: what it asks and how. */
    private void recordRequest(PromptData promptData, CompletionParameters settings, String logged) {
        logger.info("Sending request to OpenAI API endpoint: " + getApiEndpoint() + "/v1/chat/completions");
        logger.debug("Request model: " + getModelName() + ", temperature: " + settings.temperature()
                     + ", maxTokens: " + settings.maxTokens());

        Map<String, Object> requestParams = new HashMap<>();
        requestParams.put("model", getModelName());
        requestParams.put("temperature", settings.temperature());
        requestParams.put("maxTokens", settings.maxTokens());
        requestParams.put("timeout", settings.timeoutSeconds());

        // What the log records is what the request carries, not a chat-template rendering of the
        // whole conversation, which this wire never sends; see ChatCompletionMessages.
        String requestPrompt = promptData.getUserPrompt();
        observabilityLogger.aiRequestStart(getModelName(), requestPrompt, requestParams);
        if (debugLogger.isDebugEnabled()) {
            debugLogger.logAIRequestTrace(requestPrompt, getModelName(), settings.temperature(), logged);
        }
    }

    /** Records the response, whatever its status. */
    private void recordResponse(HttpResponse<String> response, String endpoint, long duration) {
        Map<String, String> responseHeaders = new HashMap<>();
        if (response.headers() != null) {
            response.headers().map().forEach((key, values) ->
                    responseHeaders.put(key, String.join(", ", values)));
        }
        SessionLogger.getInstance().logLLMResponse(
                COMPONENT, new LoggedModelResponse(getModelName(), response.body(), duration,
                                                   response.statusCode(), responseHeaders));

        logger.info("Received response from OpenAI API (status: " + response.statusCode() + ") in "
                    + duration + "ms");
        observabilityLogger.protocolOperation(new ProtocolCall("HTTPS", endpoint, "POST"),
                                              OperationOutcome.forHttpStatus(response.statusCode()),
                                              duration);
        if (debugLogger.isDebugEnabled()) {
            debugLogger.logHTTPResponse(response.statusCode(), response.body(), null);
        }
    }

    /** The completion a 200 carries, or the protocol failure that says why it carries none. */
    private String answerIn(HttpResponse<String> response, String endpoint, long duration) {
        Map<String, Object> result = replyIn(response, endpoint);
        // The provider's own token counts, so what a session cost is reported rather
        // than estimated. Absent for providers that report none; see TokenUsage.
        ReportedUsage.report(TokenUsage.from(result).orElse(null));
        String content = textIn(result, endpoint);
        // A reasoning model's thought, reported in a field beside the answer, is part of what this
        // provider said. Filed for the view while the reply is unchanged.
        ChatCompletionContent.firstChoiceReasoning(result)
                .filter(reasoning -> !reasoning.equals(content))
                .ifPresent(ThinkingView::reported);
        recordAnswer(content, duration, response.body());
        return content;
    }

    /**
     * The body of a 200 as JSON; a body that is not a JSON object is announced as every other
     * protocol failure is.
     */
    private Map<String, Object> replyIn(HttpResponse<String> response, String endpoint) {
        try {
            return ProviderJson.reply(response.body(),
                                      ProviderExchange.to(PROVIDER_ID, getModelName(), endpoint),
                                      OpenAIBackend.class);
        } catch (LLMProtocolException failure) {
            announceError(COMPONENT + ": " + failure.getMessage());
            throw failure;
        }
    }

    /**
     * The reply text, read by shape rather than by key, and in one place: "content" is PRESENT and
     * null on every response whose finish_reason is tool_calls, on a content-filter refusal, and on
     * a reasoning model that answered under reasoning_content instead -- and the shipped default
     * model is a reasoning model. Providers that return content as an array of blocks are not a
     * String either. See ChatCompletionContent.
     */
    private String textIn(Map<String, Object> result, String endpoint) {
        if (!ChatCompletionContent.hasChoices(result)) {
            announceError(COMPONENT + ": No completion choices returned.");
            throw new LLMProtocolException(PROVIDER_ID, getModelName(), endpoint,
                                           "no completion choices returned");
        }
        Optional<String> text = ChatCompletionContent.firstChoiceText(result);
        if (text.isEmpty()) {
            String detail = ChatCompletionContent.absenceDetail(result);
            announceError(COMPONENT + ": " + detail);
            throw new LLMProtocolException(PROVIDER_ID, getModelName(), endpoint, detail);
        }
        return text.get();
    }

    /** Records the answer handed back. */
    private void recordAnswer(String content, long duration, String responseBody) {
        logger.debug("Response content length: " + content.length() + " characters");
        // Log completion through observability logger only (avoids duplication)
        observabilityLogger.aiRequestComplete(getModelName(), content, duration);
        if (debugLogger.isDebugEnabled()) {
            debugLogger.logAIResponseTrace(content, duration, responseBody);
        }
    }

    /** Puts a failure in front of the user and into both logs. */
    private void announceError(String errorMsg) {
        OutputFormatter.printError(errorMsg);
        logger.error(errorMsg);
        debugLogger.error(COMPONENT, errorMsg);
    }

    /**
     * Builds the request body.
     *
     * <p>Serialized by Jackson rather than concatenated, so an image can be a content part -- an
     * object inside an array inside the content -- and the body is escaped exactly as every other
     * backend escapes it.</p>
     *
     * @param promptData  the request, images included
     * @param temperature sampling temperature
     * @param maxTokens   output cap
     * @return the request body, ready to serialize
     */
    Map<String, Object> buildBody(PromptData promptData, float temperature, int maxTokens) {
        return body(temperature, maxTokens,
                    ChatCompletionMessages.of(promptData, InlineCacheMarker.NONE, SystemPromptOpening.NONE));
    }

    /** The same body, with each image's bytes replaced by a note, for the log. */
    private Map<String, Object> elidedBody(PromptData promptData, float temperature, int maxTokens) {
        return body(temperature, maxTokens,
                    ChatCompletionMessages.elided(promptData, InlineCacheMarker.NONE, SystemPromptOpening.NONE));
    }

    private Map<String, Object> body(float temperature, int maxTokens,
                                     List<Map<String, Object>> messages) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", getModelName());
        body.put("temperature", temperature);
        // Omitted when no ceiling was asked for; the field is optional here. See OutputBudget.
        if (OutputBudget.isLimited(maxTokens)) {
            body.put("max_tokens", maxTokens);
        }
        body.put("messages", messages);
        return body;
    }
}
