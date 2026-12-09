package com.eonmux.cadetcoder.net;

/** The settings an {@link OpenAIBackend} is built from in a test, written as its four parts. */
final class OpenAiBackendSettings {

    private OpenAiBackendSettings() {
    }

    /**
     * @param model    the model every request names
     * @param baseUrl  the API's base URL, without {@code /v1}
     * @param apiKey   the bearer credential; may be {@code null}
     * @param link     the client every request is sent on, and the clock the backend reads
     * @return the settings
     */
    static BackendSettings of(String model, String baseUrl, String apiKey, BackendLink link) {
        return BackendSettings.builder(model).baseUrl(baseUrl).apiKey(apiKey)
                              .transport(link.client()).clock(link.clock()).build();
    }
}
