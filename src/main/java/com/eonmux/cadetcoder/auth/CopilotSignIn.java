package com.eonmux.cadetcoder.auth;

import com.eonmux.cadetcoder.util.Ticker;

import java.nio.file.Path;
import java.time.Clock;
import java.util.Objects;

/**
 * What a Copilot login is made with, whichever base directory it is stored under: the clock a
 * token's expiry is judged against, the ticker the device code's life is measured on, and where
 * the requests to GitHub are sent.
 *
 * <p>The base directory is given per login because the commands that log in read it from the
 * settings each time, and a setting can move it during a session.</p>
 *
 * <p>Immutable; safe to share between threads when its parts are.</p>
 *
 * @param clock     what a token's expiry is judged against
 * @param ticker    what the device code's life is measured on
 * @param transport where the requests to GitHub are sent
 */
public record CopilotSignIn(Clock clock, Ticker ticker, CopilotTransport transport) {

    /**
     * Refuses a missing part, which a login would otherwise fail on only once it reached it.
     *
     * @param clock     what a token's expiry is judged against
     * @param ticker    what the device code's life is measured on
     * @param transport where the requests to GitHub are sent
     */
    public CopilotSignIn {
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(ticker, "ticker");
        Objects.requireNonNull(transport, "transport");
    }

    /**
     * A login that stores its token under a base directory.
     *
     * @param baseDir the base directory, which holds the long-lived OAuth token
     * @return the login
     */
    public CopilotDeviceLogin under(Path baseDir) {
        return new CopilotDeviceLogin(new GitHubCopilotAuth(baseDir, clock, transport), transport, ticker);
    }
}
