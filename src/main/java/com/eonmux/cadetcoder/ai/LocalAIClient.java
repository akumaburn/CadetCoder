package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.net.BackendLink;
import com.eonmux.cadetcoder.net.BoundedHttp;
import com.eonmux.cadetcoder.net.HttpRequests;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.Ticker;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI client implementation using local Llama.cpp.
 *
 * <p>Thread-safe once constructed: the endpoint is chosen during construction and not changed
 * afterwards, and availability is an atomic flag.</p>
 */
public final class LocalAIClient implements AIClient {

    /**
     * The catalogue id this client asks about its model.
     *
     * <p>Not a models.dev provider, deliberately: whatever the local server has loaded is not in
     * any catalogue, so the lookup misses and {@code ImageChannel} lets the request through for the
     * server itself to answer.</p>
     */
    private static final String LOCAL_PROVIDER_ID = "local";

    /** Where the local server is looked for when nothing is configured. */
    private static final String DEFAULT_ENDPOINT = "http://localhost:8012";

    private static final CadetLogger LOGGER = CadetLogger.getLogger(LocalAIClient.class);

    private final        AtomicBoolean                                initialized        = new AtomicBoolean(false);
    private final        AtomicBoolean                                available          = new AtomicBoolean(false);
    private              String                                       modelName;
    private              String                                       apiEndpoint;
    private              com.eonmux.cadetcoder.net.LlamaServerBackend backend;

    /** The AI settings, whose temperature a request that names none is sent with. */
    private final AiConfig ai;
    /** The interface settings, whose verbosity says whether requests are traced in full. */
    private final UiConfig ui;
    /** The chat templates a traced request is shown formatted in. */
    private final ChatTemplateRegistry   templates;
    /** Which images the local server can be sent. */
    private final ImageChannel           images;
    /** What the server is probed and asked on, and the time the backend reads. */
    private final BackendLink            link;
    /** What the time a request took is measured on. */
    private final Ticker                 ticker;

    /**
     * @param settings the run's settings: the AI section's local endpoint, model and temperature,
     *                 and the interface section, whose verbosity says whether requests are traced
     *                 in full
     * @param shaping  the chat templates a traced request is shown formatted in, and which images
     *                 the local server can be sent
     * @param link     what the server is probed and asked on, and the time the backend reads
     * @param ticker   what the time a request took is measured on
     */
    public LocalAIClient(ClientSettings settings, RequestShaping shaping, BackendLink link,
                         Ticker ticker) {
        AiConfig ai    = settings.ai();
        this.ai        = ai;
        this.ui        = settings.ui();
        this.templates = shaping.templates();
        this.images    = shaping.images();
        this.link      = Objects.requireNonNull(link, "link");
        this.ticker    = Objects.requireNonNull(ticker, "ticker");
        this.modelName = ai.getModel();
        initializeModel(ai);
    }

    private void initializeModel(AiConfig aiConfig) {
        String modelPath = aiConfig.getLocalEndpoint();
        if (modelPath == null || modelPath.isEmpty()) {
            modelPath = DEFAULT_ENDPOINT;
        }
        this.apiEndpoint = modelPath;
        this.modelName   = aiConfig.getLocalModel() != null ? aiConfig.getLocalModel() : aiConfig.getModel();
        backend = new com.eonmux.cadetcoder.net.LlamaServerBackend(modelName, apiEndpoint, link, ticker);

        boolean reachable = checkLlamaServerAvailability();
        if (reachable) {
            OutputFormatter.printSuccess("Connected to local llama-server endpoint: " + modelPath);
            LOGGER.info("Successfully connected to local llama-server at: " + modelPath);
        } else {
            // Not on the terminal. A local endpoint that is not running is the ordinary case
            // for anyone using a hosted provider, and warning about it on every start told them
            // about a fallback path they never chose. The client that does answer announces
            // itself; if none does, the next request says so once, and says what to do.
            LOGGER.warnToFile("Local llama-server not available at: " + modelPath);
        }
        initialized.set(true);
        available.set(reachable);
    }

    /**
     * Ceiling for a startup availability probe, body included.
     *
     * <p>The request timeout above it bounds the wait for HEADERS only, so without this a probe
     * that stops mid-body blocks the caller forever. A probe that hangs stops the CLI before it has run anything.</p>
     */
    private static final int PROBE_DEADLINE_SECONDS = 15;

    /**
     * Whether llama-server is actually running: its health endpoint answers, or failing that, its
     * models endpoint does.
     *
     * @return whether the server answered
     */
    private boolean checkLlamaServerAvailability() {
        try {
            return healthAnswers() || answersOk("/v1/models");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | UncheckedIOException | IllegalArgumentException unreachable) {
            return false;
        }
    }

    /**
     * Asks the health endpoint, which a server can lack: a failure here means "ask the models
     * endpoint instead", not "unreachable".
     */
    private boolean healthAnswers() throws InterruptedException {
        try {
            return answersOk("/health");
        } catch (IOException noHealthEndpoint) {
            return false;
        }
    }

    private boolean answersOk(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequests.to(URI.create(apiEndpoint + path))
                                          .timeout(Duration.ofSeconds(5))
                                          .GET()
                                          .build();
        return BoundedHttp.send(link.client(), request, PROBE_DEADLINE_SECONDS).statusCode() == 200;
    }

    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        if (!isAvailable()) {
            throw new IllegalStateException("Local AI model is not available");
        }

        long startTime = ticker.nanos();
        traceRequest(promptData, parameters);

        // llama-server carries an image; whether the loaded model reads one is the server's
        // business, and a local model is in no catalogue, so this lets the request through. See
        // ImageChannel.
        String response = backend.complete(fit(promptData), parameters);

        traceResponse(response, ticker.since(startTime).toMillis());
        return response;
    }

    /**
     * Logs which model is asked, and at what temperature: the one asked for, else the configured;
     * prints the whole request when tracing is asked for.
     */
    private void traceRequest(PromptData promptData, Map<String, Object> parameters) {
        double temperature = parameters.containsKey("temperature") ?
                             ((Number) parameters.get("temperature")).doubleValue() :
                             ai.getTemperature();
        LOGGER.info("Sending request to local AI model: " + modelName);
        LOGGER.debug("Request temperature: " + temperature);
        if (isVerbose()) {
            OutputFormatter.printInfo("HTTP Request to local LLM:" +
                                      "\n\n Prompt: " +
                                      promptData.formattedWith(templates, ai.getChatTemplate()) +
                                      "\n\n Parameters=" +
                                      parameters);
        }
    }

    /** Logs how long the answer took and how long it is; prints it when tracing is asked for. */
    private void traceResponse(String response, long durationMillis) {
        LOGGER.info("Received response from local AI model in " + durationMillis + "ms");
        LOGGER.debug("Response length: " + response.length() + " characters");
        if (isVerbose()) {
            OutputFormatter.printInfo("HTTP Response from local LLM: " + response);
        }
    }

    /** Whether the user asked for full request/response tracing. */
    private boolean isVerbose() {
        return ui.getVerbosityLevel()
               == UiConfig.VERBOSITY.VERBOSE.ordinal();
    }

    @Override
    public boolean deliversImages(PromptData promptData) {
        return fit(promptData).hasImages();
    }

    /**
     * The request as the local server will really be sent it.
     *
     * @param promptData the request
     * @return the request, with anything this wire cannot carry removed
     */
    private PromptData fit(PromptData promptData) {
        return images.fit(promptData, backend, LOCAL_PROVIDER_ID, modelName);
    }

    @Override
    public boolean isAvailable() {
        return initialized.get() && available.get();
    }

    @Override
    public String getModelName() {
        return modelName;
    }
}
