package com.eonmux.cadetcoder.ai.providers;

/**
 * Whether a backend asks its provider not to retain the request.
 *
 * <p>What asking amounts to differs per provider and is recorded in its
 * {@link DataRetentionControl}; a provider that offers no control is unaffected either way.</p>
 */
public enum RetentionPreference {

    /** Ask the provider not to retain the request, in whatever form it reads the request in. */
    ASK_NOT_TO_RETAIN,

    /** Ask nothing, so the provider's own default applies. */
    PROVIDER_DEFAULT
}
