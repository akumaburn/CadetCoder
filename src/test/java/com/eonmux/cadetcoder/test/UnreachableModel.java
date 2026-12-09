package com.eonmux.cadetcoder.test;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.Configuration;

/**
 * Settings under which no model can be reached, for a test that runs the whole program.
 *
 * <p>A run of the program builds its own services, so a test cannot stand a stub in for the
 * provider. Left to the shipped settings, a request that falls through to chat would reach
 * whatever model server happens to be running on the developer's machine, and block on it; under
 * these settings it fails at once, as it does on a machine where nothing listens.</p>
 */
public final class UnreachableModel {

    /** The discard port of the loopback address, which no model server on a test machine serves. */
    public static final String ENDPOINT = "http://127.0.0.1:9";

    private UnreachableModel() {
    }

    /**
     * Points every way of reaching a model at an address where nothing answers.
     *
     * @param settings the settings to change
     */
    public static void configure(Configuration settings) {
        AiConfig ai = settings.getAi();
        ai.setProvider("");
        ai.setLocalEndpoint(ENDPOINT);
        ai.setApiEndpoint(ENDPOINT);
    }
}
