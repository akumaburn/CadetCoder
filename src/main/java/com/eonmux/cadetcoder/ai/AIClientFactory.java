package com.eonmux.cadetcoder.ai;

/**
 * Factory interface for creating AI clients.
 * This allows for dependency injection and testing.
 */
public interface AIClientFactory {
    /**
     * Creates a client for the local model server.
     */
    AIClient createLocalAIClient();

    /**
     * Creates a client for the configured API endpoint.
     */
    AIClient createAPIClient();
}
