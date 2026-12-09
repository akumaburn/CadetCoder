package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.net.LLMBackend;

import java.util.Map;
import java.util.Objects;

/**
 * An {@link AIClient} backed by a {@link ProviderConnector} from the registry. This is the
 * runtime bridge between the opencode-style connector/catalog system and CadetCoder's
 * existing AI pipeline: when {@code ai.provider} is configured, this client routes the
 * request to the matching connector (Anthropic, Bedrock, Google, any OpenAI-compatible
 * provider, GitHub Copilot, ...). {@link ConnectorClients} builds one from the configuration.
 *
 * <p>Thread-safe: its own state is fixed at construction, and requests from several threads share
 * its backend.</p>
 */
public final class ConnectorAIClient implements AIClient {

    private final LLMBackend   backend;
    private final String       modelName;
    private final String       providerId;
    private final ImageChannel images;

    /**
     * @param connector the connector the backend was built from
     * @param model     the model to ask
     * @param backend   the wire to the provider, built by {@code connector} for {@code model}
     * @param images    which images the provider and model can take
     */
    public ConnectorAIClient(ProviderConnector connector, String model, LLMBackend backend,
                             ImageChannel images) {
        this.providerId = connector.getId();
        this.modelName  = model;
        this.backend    = Objects.requireNonNull(backend, "backend");
        this.images     = Objects.requireNonNull(images, "images");
    }

    @Override
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        // What the wire and the model can actually take. An image the provider has nowhere to put,
        // or that this model does not read, is dropped here with a warning rather than sent and
        // answered about blind. See ImageChannel.
        return backend.complete(fit(promptData), parameters);
    }

    @Override
    public boolean deliversImages(PromptData promptData) {
        return fit(promptData).hasImages();
    }

    /**
     * The request as this connector will really send it.
     *
     * <p>Asked twice per request -- once by {@link #deliversImages}, once here -- and answering
     * twice costs nothing: the second call has nothing left to drop, and {@code ImageChannel}
     * remembers what it has already said so the reason is not printed again.</p>
     *
     * @param promptData the request
     * @return the request, with anything this provider and model cannot take removed
     */
    private PromptData fit(PromptData promptData) {
        return images.fit(promptData, backend, providerId, modelName);
    }

    @Override
    public boolean isAvailable() {
        return backend.isAvailable();
    }

    @Override
    public String getModelName() {
        return providerId + "/" + modelName;
    }
}
