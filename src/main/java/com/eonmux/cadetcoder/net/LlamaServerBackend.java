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
import java.util.Set;

/**
 * Concrete implementation of LLMBackend for interacting with a local llama-server.
 *
 * <p>Safe to use from several threads once constructed, as every backend is; see
 * {@link AbstractLLMBackend}.</p>
 */
public final class LlamaServerBackend extends AbstractLLMBackend {

    /** Backend id used in failure messages; the local llama-server has no connector id. */
    private static final String PROVIDER_ID = "llama-server";

    /** What every log line and error from this backend is prefixed with. */
    private static final String COMPONENT = "LlamaServerBackend";

    /** Turns on the full request and response traces, which are otherwise left out. */
    private static final String VERBOSE_TRACE_PROPERTY = "cadet.debug.trace.verbose";

    private final boolean             available;
    private final CadetLogger         logger;
    private final DebugLogger         debugLogger;
    private final ObservabilityLogger observabilityLogger;
    /** What the time a request took is measured on. */
    private final Ticker              ticker;

    /**
     * @param modelName   the model every request names
     * @param apiEndpoint the server's base URL, without {@code /v1}
     * @param link        the client every request is sent on, and the clock the backend reads
     * @param ticker      what the time a request took is measured on
     */
    public LlamaServerBackend(String modelName, String apiEndpoint, BackendLink link, Ticker ticker) {
        super(modelName, apiEndpoint, PROVIDER_ID, link);
        this.ticker              = Objects.requireNonNull(ticker, "ticker");
        this.logger              = CadetLogger.getLogger(LlamaServerBackend.class);
        this.debugLogger         = DebugLogger.getInstance();
        this.observabilityLogger = ObservabilityLogger.forComponent(COMPONENT);

        // An endpoint being CONFIGURED is not a connection. Announcing "Connected to local
        // llama.cpp server at ..." on the strength of a non-empty string, with nothing contacted,
        // would be contradicted a moment later by a probe printing "not available" for the same
        // address. Whichever client actually ends up answering says so; that is the line worth
        // printing, and it is printed once.
        this.available = apiEndpoint != null && !apiEndpoint.isEmpty();
        if (available) {
            logger.info("llama.cpp endpoint configured: " + apiEndpoint);
        }
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    /**
     * The image types this wire takes.
     *
     * <p>llama-server implements the OpenAI Chat Completions API, {@code image_url} parts included,
     * and serves them to a multimodal model loaded with a projector. Whether the loaded model reads
     * images is the server's business: a local model is never in the models.dev catalogue, so
     * {@code ai/ImageChannel} lets the request go and the server answers for it.</p>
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
     * @throws LLMException when the server does not yield a completion
     */
    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        CompletionParameters settings = CompletionParameters.read(parameters, 0.2f, 300);
        String endpoint = getApiEndpoint() + "/v1/chat/completions";

        String requestBody = ProviderJson.request(
                buildBody(promptData, settings.temperature(), settings.maxTokens()));
        String loggedBody  = loggedBody(promptData, settings, requestBody);

        long startTime = ticker.nanos();
        recordRequest(promptData, settings, loggedBody);

        HttpRequest request = HttpRequests.to(URI.create(endpoint))
                                          .timeout(Duration.ofSeconds(settings.timeoutSeconds()))
                                          .header("Content-Type", "application/json")
                                          .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                                          .build();
        // Log LLM request with full payload
        SessionLogger.getInstance().logLLMRequest(
                COMPONENT, new LoggedModelRequest(getModelName(), endpoint, loggedBody, parameters));

        HttpResponse<String> response = sendWithRetry(request);
        long duration = ticker.since(startTime).toMillis();
        recordResponse(response, endpoint, duration);
        rejectUnlessAnswered(response, endpoint);
        return answerIn(response, endpoint, duration);
    }

    /**
     * A failed provider call is not a completion: raised on the typed failure channel so callers
     * cannot mistake it for the model's answer.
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
     * file that outlives the session. See ChatCompletionMessages.
     */
    private String loggedBody(PromptData promptData, CompletionParameters settings, String sent) {
        return promptData.hasImages()
               ? ProviderJson.request(elidedBody(promptData, settings.temperature(), settings.maxTokens()))
               : sent;
    }

    /** Records the request about to be sent: what it asks and how. */
    private void recordRequest(PromptData promptData, CompletionParameters settings, String loggedBody) {
        logger.info("Sending request to llama-server endpoint: " + getApiEndpoint() + "/v1/chat/completions");
        logger.debug("Request model: " + getModelName() + ", temperature: " + settings.temperature()
                     + ", maxTokens: " + settings.maxTokens());
        // What the log records is what the request carries, not a chat-template rendering of the
        // whole conversation, which this wire never sends; see ChatCompletionMessages.
        String logPrompt = promptData.getUserPrompt();

        Map<String, Object> requestParams = new HashMap<>();
        requestParams.put("model", getModelName());
        requestParams.put("temperature", settings.temperature());
        requestParams.put("maxTokens", settings.maxTokens());
        requestParams.put("timeout", settings.timeoutSeconds());
        observabilityLogger.aiRequestStart(getModelName(), logPrompt, requestParams);

        if (verboseTrace()) {
            debugLogger.logAIRequestTrace(logPrompt, getModelName(), settings.temperature(), loggedBody);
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

        logger.info("Received response from llama-server (status: " + response.statusCode() + ") in "
                    + duration + "ms");
        observabilityLogger.protocolOperation(new ProtocolCall("HTTPS", endpoint, "POST"),
                                              OperationOutcome.forHttpStatus(response.statusCode()),
                                              duration);
        if (verboseTrace()) {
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
        // A reasoning model's thought, reported in a field beside the answer, is part of
        // what this provider said. Filed for the view while the reply is unchanged.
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
                                      LlamaServerBackend.class);
        } catch (LLMProtocolException failure) {
            announceError(COMPONENT + ": " + failure.getMessage());
            throw failure;
        }
    }

    /**
     * The reply text, read by the same code as every other Chat Completions provider, so a
     * reasoning model that answers under {@code reasoning_content} -- which llama-server does for
     * the models that emit one -- and a turn cut off at the output limit are both reported rather
     * than handed back as an empty reply. See ChatCompletionContent.
     */
    private String textIn(Map<String, Object> result, String endpoint) {
        if (!ChatCompletionContent.hasChoices(result)) {
            announceError(COMPONENT + ": No completion choices returned.");
            throw new LLMProtocolException(PROVIDER_ID, getModelName(), endpoint,
                                           "no completion choices returned");
        }
        return ChatCompletionContent.firstChoiceText(result)
                .orElseThrow(() -> new LLMProtocolException(
                        PROVIDER_ID, getModelName(), endpoint, ChatCompletionContent.absenceDetail(result)));
    }

    /** Records the answer handed back. */
    private void recordAnswer(String content, long duration, String responseBody) {
        logger.debug("Response content length: " + content.length() + " characters");
        // Backend-level debug logging (centralized for this backend)
        debugLogger.logAIResponse(content, duration);
        // Log completion through observability logger (command-level observability)
        observabilityLogger.aiRequestComplete(getModelName(), content, duration);
        if (verboseTrace()) {
            debugLogger.logAIResponseTrace(content, duration, responseBody);
        }
    }

    /** Whether the full traces are wanted: debug logging on, and the verbose trace asked for. */
    private boolean verboseTrace() {
        return debugLogger.isDebugEnabled() && Boolean.getBoolean(VERBOSE_TRACE_PROPERTY);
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
        body.put("messages", messages);
        body.put("temperature", temperature);
        // Omitted when no ceiling was asked for; the field is optional here. See OutputBudget.
        if (OutputBudget.isLimited(maxTokens)) {
            body.put("max_tokens", maxTokens);
        }
        body.put("stream", false);
        return body;
    }
}
