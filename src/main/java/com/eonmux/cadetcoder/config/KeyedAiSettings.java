package com.eonmux.cadetcoder.config;


import java.util.Locale;

/**
 * The AI settings that are kept per provider or per model rather than once: a provider's options
 * and a model's input window.
 *
 * <h2>Why these settings need a path of their own</h2>
 *
 * <p>Every other setting is a scalar with a setter, and these are maps. Three connectors cannot be
 * reached without a provider option: Azure builds its endpoint from {@code resourceName}, and both
 * Cloudflare connectors build theirs from {@code accountId} and {@code gatewayId}. With those
 * unset, Azure is unreachable and Cloudflare gets a URL with holes in it that looks configured and
 * answers 404. Without this the only way to set them would be to hand-edit {@code config.json},
 * which nothing tells the user.</p>
 *
 * <h2>Why the provider is not filed under the name that was typed</h2>
 *
 * <p>Setting names are matched without regard to case, and {@code ConnectorAIClient} looks an
 * option up by the connector's id and nothing else. Filed as typed,
 * {@code ai.providerOptions.Azure.resourceName} would be accepted, saved and printed back by
 * {@code cadet config}, and never read. The option is filed under the id the lookup uses.</p>
 *
 * <p>Stateless; the AI settings it changes are not thread-safe (see {@link Configuration}).</p>
 */
final class KeyedAiSettings {

    /** How a per-provider option is named, e.g. {@code ai.providerOptions.azure.resourceName}. */
    static final String PROVIDER_OPTION_PREFIX = "providerOptions.";

    /** How a model's window is named, e.g. {@code ai.modelContextTokens.local/qwen3-coder}. */
    static final String MODEL_WINDOW_PREFIX = "modelContextTokens.";

    private KeyedAiSettings() {
    }

    /**
     * Sets one option belonging to one provider.
     *
     * @param ai       the AI settings to modify
     * @param property the property as typed, beginning {@code providerOptions.}
     * @param value    the new value; blank removes the option
     */
    static void applyProviderOption(AiConfig ai, String property, String value) {
        String[] parts = property.split("\\.", 3);
        if (parts.length != 3 || parts[1].isBlank() || parts[2].isBlank()) {
            throw new IllegalArgumentException(
                    "A provider option is named ai.providerOptions.<provider>.<option>, for example "
                    + "ai.providerOptions.azure.resourceName. '" + property + "' is not.");
        }
        String provider = canonicalProvider(parts[1].trim());
        String option   = parts[2];

        if (value == null || value.isBlank()) {
            ai.removeProviderOption(provider, option);
            return;
        }
        ai.setProviderOption(provider, option, value.trim());
    }

    /**
     * Gives one model its input window, as {@code models context} does for the active model.
     *
     * <p>Everything after the prefix is the key, dots included: a model id such as
     * {@code qwen2.5-coder} holds dots of its own, and splitting it at them would file the window
     * under a model that does not exist.</p>
     *
     * @param ai       the AI settings to modify
     * @param property the property as typed, beginning {@code modelContextTokens.}
     * @param value    the window in tokens; blank or {@code 0} removes it
     */
    static void applyModelWindow(AiConfig ai, String property, String value) {
        String key   = property.substring(MODEL_WINDOW_PREFIX.length()).trim();
        int    slash = key.indexOf('/');
        if (slash <= 0 || slash == key.length() - 1) {
            throw new IllegalArgumentException(
                    "A model's window is named ai.modelContextTokens.<provider>/<model>, for example "
                    + "ai.modelContextTokens.local/qwen3-coder. '" + property + "' is not.");
        }
        String filed = AiConfig.modelWindowKey(
                canonicalProvider(key.substring(0, slash).trim()), key.substring(slash + 1).trim());
        if (value == null || value.isBlank() || value.trim().equals("0")) {
            ai.removeModelWindow(filed);
            return;
        }
        ai.giveModelWindow(filed, SettingValues.atLeast(property, value, 1));
    }

    /**
     * A connector's id, given whatever case the provider's name was typed in.
     *
     * <p>Every connector id is lower case, which the registry enforces as it registers them, so the
     * name lower-cased is the id of the connector it names. A name matching no connector is filed
     * the same way rather than refused, so a setting saved for a connector this version does not
     * know is still found by the version that does.</p>
     *
     * @param typed the provider name as the user wrote it
     * @return the id to file the option under
     */
    private static String canonicalProvider(String typed) {
        return typed.toLowerCase(Locale.ROOT);
    }
}
