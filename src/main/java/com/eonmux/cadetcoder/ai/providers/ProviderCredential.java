package com.eonmux.cadetcoder.ai.providers;

import java.util.function.Supplier;

/**
 * A provider's credential, as a backend is built with it.
 *
 * <p>Immutable. The source, when there is one, is thread-safe as every backend's requests are.</p>
 *
 * @param apiKey the credential as it stands now; {@code null} when there is none, as for a provider
 *               that needs none or signs its requests another way
 * @param source where to re-read it for each request, for a provider whose credential expires
 *               during a run; {@code null} when the key is fixed
 */
public record ProviderCredential(String apiKey, Supplier<String> source) {

    /**
     * A credential that does not change for the life of the backend.
     *
     * @param apiKey the credential; {@code null} when there is none
     * @return the credential
     */
    public static ProviderCredential fixed(String apiKey) {
        return new ProviderCredential(apiKey, null);
    }
}
