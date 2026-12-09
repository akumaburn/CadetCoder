package com.eonmux.cadetcoder.config;

/**
 * The {@code ai} section of {@code config.json}.
 *
 * <p>Not thread-safe; see {@link Configuration}.</p>
 */
public final class AiConfig {

    /** Coldest and hottest a provider will accept; outside it, every request is a 400. */
    private static final float MIN_TEMPERATURE = 0.0f;
    private static final float MAX_TEMPERATURE = 2.0f;

    /** Shortest deadline that still lets a request happen at all. */
    private static final int MIN_COMPLETION_TIMEOUT_SECONDS = 1;

    private String localEndpoint            = "http://localhost:8012";
    private String localModel               = "llama3-8b-q4";
    private float  temperature              = 0.7f;
    /**
     * Ceiling on what the model may say back, sent to the provider as {@code max_tokens}, or
     * {@code 0} to ask for none.
     *
     * <p>Not the context window, which is {@link #contextTokens}: one is what the model may
     * generate and the other what it can take in, and they have no reason to agree.</p>
     *
     * <p>Nothing is asked for by default. How long an answer needs to be is not knowable before
     * it is written, and a number guessed in advance is only ever wrong in the direction that
     * truncates. Left unasked, a provider falls back to what the model can actually produce.
     * See {@code net/OutputBudget} for the measurements behind this, and for the one wire whose
     * API requires the field.</p>
     */
    private int    maxTokens                = 0;

    /**
     * Tokens the model can take as INPUT, used to budget the prompt.
     *
     * <p>{@code 0} means resolve it automatically: the active model's published context length
     * from the models.dev catalog, or a conservative default when the model is not in the
     * catalog. Set a value to override that. See {@code ai/ContextWindow}.</p>
     */
    private int    contextTokens            = 0;

    /**
     * Input windows given by hand for particular models, keyed {@code provider/model}.
     *
     * <p>For a model the catalog does not describe -- a local server, a private deployment --
     * whose window would otherwise be assumed. Kept per model because a window is a property
     * of the model: {@link #contextTokens} applies to every model and stays wrong after a
     * switch. See {@code ai/ContextWindow} for which one wins.</p>
     */
    private java.util.Map<String, Integer> modelContextTokens = new java.util.LinkedHashMap<>();
    private String apiKey                   = "";
    private String apiEndpoint              = "https://api.openai.com/v1";
    private String model                    = "o1-mini";

    /**
     * The model a stuck run hands over to, empty when there is nobody stronger to ask.
     *
     * <p>A run that stops making progress -- several rounds of thinking that certify nothing new
     * and fix no mismatch -- escalates to this model and tells it what it has walked into. It has
     * to be named rather than guessed: which of two models is the stronger one is a fact about
     * the account paying for them, and a tool that picked one would be spending somebody's money
     * on a judgement it has no way to make.</p>
     *
     * <p>It names a model on the configured {@code provider}, so the credentials, endpoint and
     * options a run already has are the ones it escalates with.</p>
     */
    private String escalateTo = "";
    /**
     * How long one request may take before it is abandoned.
     *
     * <p>This bounds the wait for response headers, and nothing here streams, so for a
     * completion it is the whole generation: a provider sends no headers until the model has
     * finished writing. At 60 seconds a reasoning model working on a large agentic prompt is cut
     * off mid-answer -- and because how long a model thinks varies with what it is asked, the same
     * run works and then does not. One ordinary question to {@code deepseek/deepseek-v4-flash}
     * through Command Code takes 25 seconds.</p>
     *
     * <p>An endpoint that is actually down is still reported in about ten seconds, by
     * {@code AbstractLLMBackend.DEFAULT_CONNECT_TIMEOUT_SECONDS}, so the longer wait is only
     * ever spent on a provider that accepted the connection and is working.</p>
     */
    private int    completionTimeoutSeconds = 300;

    private String  chatTemplate           = "chatml";

    // Connector/catalog configuration (opencode-style providers + models.dev model list).
    // When provider is non-empty and names a known connector, requests route through it.
    private String provider = "";
    // Per-provider API keys, keyed by connector id (e.g. "anthropic" -> "sk-...").
    private java.util.Map<String, String> providerApiKeys = new java.util.HashMap<>();
    // Per-provider options, keyed by connector id then option name
    // (e.g. "amazon-bedrock" -> {"region": "us-east-1"}; "azure" -> {"resourceName": "..."}).
    private java.util.Map<String, java.util.Map<String, String>> providerOptions = new java.util.HashMap<>();

    /**
     * Whether a provider that can promise not to retain a request is asked to promise it.
     *
     * <p>Every request carries the files, diffs and prompts of whatever is being worked on, so
     * the interesting default is the private one: this is {@code true} unless it is turned off.
     * A connector with no way to enforce it is unaffected -- the setting adds a header where
     * there is one to add, and changes nothing where there is not, so leaving it on costs
     * nothing on providers that cannot honour it.</p>
     *
     * <p>It can be refused. A gateway reselling a model whose upstream will not agree to zero
     * retention answers 422 rather than quietly retaining the request, which is the right
     * failure: the alternative is a promise silently not kept. The message that reports it names
     * both ways out -- a model whose upstream does agree, or turning this off deliberately.</p>
     */
    private boolean zeroDataRetention = true;

    /**
     * Whether a task is driven to the end rather than to the first plausible stopping point.
     *
     * <p>An agentic loop ends when the model says it is finished, and a model says it is
     * finished when it has done the part of the work it can see. The parts it cannot see from
     * there -- the test it did not run, the second caller it did not update, the half of the
     * request it answered in prose instead of in code -- are exactly the parts that get left
     * behind, and the loop has no way to tell that ending apart from a real one.</p>
     *
     * <p>With this on, a claim of completion is not the end of the run: the model is sent back
     * to check its own claim against the original request, and only an answer that survives
     * that ends the run. It costs turns, which is why it is off unless it is asked for.</p>
     */
    private boolean uberMode = false;

    public String getLocalEndpoint() {
        return localEndpoint;
    }

    public void setLocalEndpoint(String localEndpoint) {
        this.localEndpoint = localEndpoint;
    }

    public int getCompletionTimeoutSeconds() {
        return completionTimeoutSeconds;
    }

    /**
     * @param completionTimeoutSeconds how long one request may take; at least one second,
     *                                 because a deadline of zero abandons every request the
     *                                 moment it is made
     */
    public void setCompletionTimeoutSeconds(int completionTimeoutSeconds) {
        this.completionTimeoutSeconds = SettingCorrections.atLeast(completionTimeoutSeconds, MIN_COMPLETION_TIMEOUT_SECONDS);
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    /** @return the model a stuck run hands over to, or empty when there is nobody to hand to */
    public String getEscalateTo() {
        return escalateTo;
    }

    /** @param escalateTo a model on the configured provider, or empty for no hand-over */
    public void setEscalateTo(String escalateTo) {
        this.escalateTo = escalateTo == null ? "" : escalateTo.trim();
    }

    public float getTemperature() {
        return temperature;
    }

    /**
     * @param temperature how much the model may vary its answer, between {@code 0.0} and
     *                    {@code 2.0}; a value outside what providers accept is a 400 on every
     *                    request rather than a livelier model
     */
    public void setTemperature(float temperature) {
        this.temperature = SettingCorrections.within(temperature, MIN_TEMPERATURE, MAX_TEMPERATURE);
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    /** @param maxTokens the ceiling on what the model may say back, or {@code 0} for none */
    public void setMaxTokens(int maxTokens) {
        this.maxTokens = SettingCorrections.atLeast(maxTokens, 0);
    }

    /** @return the configured context window in tokens, or {@code 0} to resolve it automatically */
    public int getContextTokens() {
        return contextTokens;
    }

    /** @param contextTokens the input window, or {@code 0} to resolve it from the catalog */
    public void setContextTokens(int contextTokens) {
        this.contextTokens = SettingCorrections.atLeast(contextTokens, 0);
    }

    /**
     * @return the windows given by hand, keyed {@code provider/model}, as a read-only view;
     *         never {@code null}
     */
    public java.util.Map<String, Integer> getModelContextTokens() {
        return java.util.Collections.unmodifiableMap(modelContextTokens);
    }

    /** @param windows the windows given by hand; {@code null} means none */
    public void setModelContextTokens(java.util.Map<String, Integer> windows) {
        this.modelContextTokens = windows != null ? new java.util.LinkedHashMap<>(windows)
                                                  : new java.util.LinkedHashMap<>();
    }

    /**
     * How a window given by hand is filed.
     *
     * @param providerId the provider the model is reached through
     * @param modelId    the model
     * @return the key in {@code ai.modelContextTokens}
     */
    public static String modelWindowKey(String providerId, String modelId) {
        return providerId + "/" + modelId;
    }

    /**
     * Gives one model its input window by hand.
     *
     * @param modelKey the model, keyed {@code provider/model}
     * @param tokens   the window in tokens
     */
    public void giveModelWindow(String modelKey, int tokens) {
        modelContextTokens.put(modelKey, tokens);
    }

    /**
     * Takes back the window given by hand to one model, so it is resolved again.
     *
     * @param modelKey the model, keyed {@code provider/model}
     * @return whether a window had been given to it
     */
    public boolean removeModelWindow(String modelKey) {
        return modelContextTokens.remove(modelKey) != null;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getApiEndpoint() {
        return apiEndpoint;
    }

    public void setApiEndpoint(String apiEndpoint) {
        this.apiEndpoint = apiEndpoint;
    }

    public String getLocalModel() {
        return localModel;
    }

    public void setLocalModel(String localModel) {
        this.localModel = localModel;
    }

    public String getChatTemplate() {
        return chatTemplate;
    }

    public void setChatTemplate(String chatTemplate) {
        this.chatTemplate = chatTemplate;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    /** @return the saved API keys, keyed by connector id, as a read-only view */
    public java.util.Map<String, String> getProviderApiKeys() {
        return java.util.Collections.unmodifiableMap(providerApiKeys);
    }

    public void setProviderApiKeys(java.util.Map<String, String> providerApiKeys) {
        this.providerApiKeys = providerApiKeys != null ? new java.util.HashMap<>(providerApiKeys)
                                                       : new java.util.HashMap<>();
    }

    /**
     * Saves the API key of one provider, replacing any it had.
     *
     * @param providerId the connector id
     * @param key        the key
     */
    public void saveProviderApiKey(String providerId, String key) {
        providerApiKeys.put(providerId, key);
    }

    /**
     * Forgets the API key saved for one provider.
     *
     * @param providerId the connector id
     * @return the key that was saved, or {@code null} when there was none
     */
    public String forgetProviderApiKey(String providerId) {
        return providerApiKeys.remove(providerId);
    }

    public boolean isZeroDataRetention() {
        return zeroDataRetention;
    }

    public void setZeroDataRetention(boolean zeroDataRetention) {
        this.zeroDataRetention = zeroDataRetention;
    }

    public boolean isUberMode() {
        return uberMode;
    }

    public void setUberMode(boolean uberMode) {
        this.uberMode = uberMode;
    }

    /**
     * @return the options of every provider, keyed by connector id and then option name, as a
     *         read-only view
     */
    public java.util.Map<String, java.util.Map<String, String>> getProviderOptions() {
        java.util.Map<String, java.util.Map<String, String>> view = new java.util.HashMap<>();
        providerOptions.forEach((provider, options) ->
                view.put(provider, options == null ? null
                                                   : java.util.Collections.unmodifiableMap(options)));
        return java.util.Collections.unmodifiableMap(view);
    }

    public void setProviderOptions(java.util.Map<String, java.util.Map<String, String>> providerOptions) {
        this.providerOptions = new java.util.HashMap<>();
        if (providerOptions != null) {
            providerOptions.forEach((provider, options) -> this.providerOptions.put(
                    provider, options == null ? null : new java.util.LinkedHashMap<>(options)));
        }
    }

    /**
     * Sets one option of one provider.
     *
     * @param providerId the connector id
     * @param option     the option's name
     * @param value      its value
     */
    public void setProviderOption(String providerId, String option, String value) {
        providerOptions.computeIfAbsent(providerId, id -> new java.util.LinkedHashMap<>())
                       .put(option, value);
    }

    /**
     * Removes one option of one provider, and the provider's entry once it has none left.
     *
     * @param providerId the connector id
     * @param option     the option's name
     */
    public void removeProviderOption(String providerId, String option) {
        java.util.Map<String, String> options = providerOptions.get(providerId);
        if (options == null) {
            return;
        }
        options.remove(option);
        if (options.isEmpty()) {
            providerOptions.remove(providerId);
        }
    }
}
