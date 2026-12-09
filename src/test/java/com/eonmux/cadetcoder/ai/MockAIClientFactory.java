package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.request.PromptData;

import java.util.Map;

/**
 * Mock AI client factory for testing purposes.
 *
 * <p>Its clients answer with what the test set and say what the test said about whether they are
 * available. Nothing is probed or sent: neither a local server nor an API endpoint is contacted.</p>
 */
public class MockAIClientFactory implements AIClientFactory {

    private final AIClient localClient = new StandIn("mock-local-model", true);
    private final AIClient apiClient   = new StandIn("mock-api-model", false);

    private volatile boolean localClientAvailable = false;
    private volatile boolean apiClientAvailable   = true;
    private volatile String  localResponse        = "Mock local response";
    private volatile String  apiResponse          = "Mock API response";

    @Override
    public AIClient createLocalAIClient() {
        return localClient;
    }

    @Override
    public AIClient createAPIClient() {
        return apiClient;
    }

    // Configuration methods for tests
    public void setLocalClientAvailable(boolean available) {
        this.localClientAvailable = available;
    }

    public void setApiClientAvailable(boolean available) {
        this.apiClientAvailable = available;
    }

    public void setLocalResponse(String response) {
        this.localResponse = response;
    }

    public void setApiResponse(String response) {
        this.apiResponse = response;
    }

    /** One of the two clients, answering with whatever the test has set for it. */
    private final class StandIn implements AIClient {

        private final String  modelName;
        private final boolean local;

        private StandIn(String modelName, boolean local) {
            this.modelName = modelName;
            this.local     = local;
        }

        @Override
        public String complete(PromptData promptData, Map<String, Object> parameters) {
            return local ? localResponse : apiResponse;
        }

        @Override
        public boolean isAvailable() {
            return local ? localClientAvailable : apiClientAvailable;
        }

        @Override
        public String getModelName() {
            return modelName;
        }
    }
}
