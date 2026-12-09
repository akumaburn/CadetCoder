package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.net.BackendLink;
import com.eonmux.cadetcoder.net.BoundedHttp;
import com.eonmux.cadetcoder.net.HttpRequests;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI client implementation using remote API.
 *
 * <p>Thread-safe once constructed: the endpoint is chosen during construction and not changed
 * afterwards, and availability is an atomic flag.</p>
 */
public final class APIClient implements AIClient {
    private final AtomicBoolean                        available = new AtomicBoolean(false);
    private final String                               apiKey;
    /** What the endpoints are probed and asked on, and the time the backend reads. */
    private final BackendLink                          link;
    private       String                               apiEndpoint;
    private       String                               modelName;
    private       com.eonmux.cadetcoder.net.LLMBackend backend;

    /**
     * Which connector's catalogue entry describes the model this client is talking to.
     *
     * <h2>Why it is not simply "openai"</h2>
     *
     * <p>This client exists for the case where no connector is configured: it posts to whatever
     * {@code ai.apiEndpoint} names, which is an OpenAI-shaped endpoint and frequently not OpenAI's.
     * Asking models.dev about "openai" therefore answered a question about a different provider's
     * model that happens to share an id -- and since the catalogue is consulted to decide whether a
     * model reads pictures, a custom endpoint serving its own {@code gpt-3.5-turbo} had every image
     * dropped on the strength of what OpenAI's model of that name cannot do.</p>
     *
     * <p>{@code null} when nothing says which provider this is, which is the ordinary case here.
     * The catalogue then has nothing to match and the endpoint answers for itself, which is what
     * {@code ImageChannel} does for every model it has never heard of.</p>
     */
    private       String                               catalogueProviderId;

    /** The AI settings, whose values fill in what a request does not ask for itself. */
    private final AiConfig ai;
    /** The interface settings, whose verbosity says whether requests are traced in full. */
    private final UiConfig ui;
    /** Which images the endpoint's model can be sent. */
    private final ImageChannel           images;

    /**
     * @param aiConfig  the AI settings: the endpoints, the key, the model and its defaults
     * @param ui        the interface settings, whose verbosity says whether requests are traced
     * @param images    which images the endpoint's model can be sent
     * @param link      what the endpoints are probed and asked on, and the time the backend reads
     */
    public APIClient(AiConfig aiConfig, UiConfig ui, ImageChannel images, BackendLink link) {
        this.ai         = aiConfig;
        this.ui         = ui;
        this.images     = Objects.requireNonNull(images, "images");
        this.apiKey     = aiConfig.getApiKey();
        this.link       = Objects.requireNonNull(link, "link");

        // Try the local endpoint first, then the configured API endpoint. A model loaded by a
        // local server is in no catalogue, so there is no provider to name for it.
        connect(aiConfig.getLocalEndpoint(), aiConfig.getLocalModel(), null);
        if (!isAvailable()) {
            // Which endpoint this client settled on is internal bookkeeping; the user asked a
            // question, not for a tour of the selection algorithm.
            com.eonmux.cadetcoder.logging.DebugLogger.getInstance().debug("APIClient",
                    "Local endpoint unavailable, falling back to the API endpoint");
            connect(aiConfig.getApiEndpoint(), aiConfig.getModel(), named(aiConfig.getProvider()));
        }
    }

    /**
     * Points this client at one endpoint and probes it.
     *
     * @param endpoint   the endpoint to post to
     * @param model      the model it serves
     * @param providerId the catalogue entry describing the model, or {@code null} when none does
     */
    private void connect(String endpoint, String model, String providerId) {
        this.apiEndpoint         = endpoint;
        this.modelName           = model;
        this.catalogueProviderId = providerId;
        this.backend             = new com.eonmux.cadetcoder.net.OpenAIBackend(modelName, apiEndpoint, apiKey,
                                                                               link);
        checkAvailability();
    }

    /**
     * @param providerId what configuration says the provider is
     * @return the id, or {@code null} when nothing was configured
     */
    private static String named(String providerId) {
        return providerId == null || providerId.isBlank() ? null : providerId.trim();
    }

    /**
     * Ceiling for the startup availability probe, body included.
     *
     * <p>The request timeout above it bounds the wait for HEADERS only, so without this a probe
     * that stops mid-body blocks the caller forever. A probe that hangs stops the CLI before it has run anything.</p>
     */
    private static final int PROBE_DEADLINE_SECONDS = 15;

    private void checkAvailability() {
        try {
            int status = healthStatus();
            if (status == 200) {
                available.set(true);
                OutputFormatter.printSuccess("API client connected successfully");
            } else {
                available.set(false);
                com.eonmux.cadetcoder.logging.DebugLogger.getInstance().debug("APIClient",
                        "Availability probe returned HTTP " + status);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            probeFailed(e);
        } catch (IOException | IllegalArgumentException e) {
            probeFailed(e);
        }
    }

    /** @return the HTTP status the endpoint's health check answers with */
    private int healthStatus() throws IOException, InterruptedException {
        HttpRequest request = HttpRequests.to(URI.create(apiEndpoint + "/health"))
                                          .timeout(Duration.ofSeconds(5))
                                          .GET()
                                          .build();
        HttpResponse<String> response = BoundedHttp.send(link.client(), request, PROBE_DEADLINE_SECONDS);
        return response.statusCode();
    }

    private void probeFailed(Exception e) {
        available.set(false);
        // getMessage() is null for plenty of exceptions -- a bare ConnectException among them --
        // and "API client connection failed: null" is the least useful thing a terminal can say.
        // The type is the part a reader can act on when there is no message.
        String cause = e.getMessage() == null || e.getMessage().isBlank()
                       ? e.getClass().getSimpleName()
                       : e.getMessage();
        com.eonmux.cadetcoder.logging.DebugLogger.getInstance()
                .error("APIClient", "Connection probe failed: " + cause, e);
    }

    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        if (!isAvailable()) {
            throw new IllegalStateException("API client is not available");
        }

        // What was asked for, with the configured values filled in for whatever was not. The
        // caller's map is left as it was found: a request's settings written into a map somebody
        // kept became the next request's, silently.
        Map<String, Object> settings = RequestSettings.filledIn(parameters, ai);
        traceRequest(promptData, settings);
        // Whether the model this endpoint serves reads images. The wire itself carries them; see
        // ImageChannel for why the model is asked here rather than by the provider.
        String response = backend.complete(fit(promptData), settings);
        if (isVerbose()) {
            OutputFormatter.printInfo("HTTP Response from LLM: " + response);
        }
        return response;
    }

    /**
     * Prints the request in full when tracing is asked for.
     *
     * <p>Gated on VERBOSE, matching LocalAIClient. Ungated, this dumped the ENTIRE system prompt,
     * the entire user prompt (which carries file contents and command output) and then the entire
     * response to the terminal on every single request -- burying the run, and putting the
     * project's source on screen for anyone looking over the user's shoulder or reading a pasted
     * transcript. It is a debugging aid, so it is asked for rather than assumed.</p>
     */
    private void traceRequest(PromptData promptData, Map<String, Object> settings) {
        if (isVerbose()) {
            OutputFormatter.printInfo("HTTP Request to LLM: prompt=" +
                                      promptData.getUserPrompt() +
                                      ", systemPrompt=" +
                                      promptData.getSystemPrompt() +
                                      ", parameters=" +
                                      settings);
        }
    }

    /** Whether the user asked for full request/response tracing. */
    private boolean isVerbose() {
        return ui.getVerbosityLevel()
               >= UiConfig.VERBOSITY.VERBOSE.ordinal();
    }

    @Override
    public boolean deliversImages(PromptData promptData) {
        return fit(promptData).hasImages();
    }

    /**
     * The request as this endpoint will really be sent it.
     *
     * @param promptData the request
     * @return the request, with anything this endpoint's model cannot read removed
     */
    private PromptData fit(PromptData promptData) {
        return images.fit(promptData, backend, catalogueProviderId, modelName);
    }

    @Override
    public boolean isAvailable() {
        return available.get();
    }

    @Override
    public String getModelName() {
        return modelName;
    }
}
