package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.UiConfig;

import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The run's settings a client of the model is built from: which provider and model to connect to,
 * how much of each request to trace, where a login is kept, and which conversation the requests
 * belong to.
 *
 * <p>Immutable as a holder; the sections it holds are the run's own and are read when a client is
 * built.</p>
 *
 * @param ai        the AI settings, which name the provider, the model and their credentials
 * @param ui        the interface settings, whose verbosity says whether requests are traced
 * @param baseDir   the base directory, read when a client is built, which holds a Copilot login;
 *                  read then rather than once because a setting can move it during a session
 * @param sessionId the id of the run's session, read when asked, which a gateway that routes by
 *                  conversation is sent
 */
public record ClientSettings(AiConfig ai, UiConfig ui, Supplier<Path> baseDir,
                             Supplier<String> sessionId) {

    /**
     * Refuses a missing part, which the first client built would otherwise fail on.
     *
     * @param ai        the AI settings
     * @param ui        the interface settings
     * @param baseDir   the base directory
     * @param sessionId the id of the run's session
     */
    public ClientSettings {
        Objects.requireNonNull(ai, "ai");
        Objects.requireNonNull(ui, "ui");
        Objects.requireNonNull(baseDir, "baseDir");
        Objects.requireNonNull(sessionId, "sessionId");
    }
}
