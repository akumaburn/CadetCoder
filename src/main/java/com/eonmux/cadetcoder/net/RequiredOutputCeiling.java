package com.eonmux.cadetcoder.net;

/**
 * The output ceiling to send on a wire that cannot be told "no limit".
 *
 * <p>The Anthropic Messages wire requires {@code max_tokens}, and the honest number is the one the
 * model's provider publishes. What a provider publishes is known to the layer that reads the model
 * catalog, not to the wire, so the wire asks this.</p>
 *
 * <p>Implementations are thread-safe: one wire serves several threads.</p>
 */
@FunctionalInterface
public interface RequiredOutputCeiling {

    /**
     * The ceiling to send.
     *
     * @param providerId the connector the request is going to
     * @param modelId    the model being asked
     * @param vendorId   the catalog id of the vendor whose protocol the wire speaks, asked when the
     *                   connector itself is not catalogued
     * @return the ceiling; always positive
     */
    int forRequiredCeiling(String providerId, String modelId, String vendorId);
}
