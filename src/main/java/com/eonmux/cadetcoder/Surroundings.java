package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.build.ReleaseSource;
import com.eonmux.cadetcoder.commands.WebSearchSource;
import com.eonmux.cadetcoder.util.Ticker;

import java.time.Clock;
import java.util.Objects;

/**
 * What a run of the program reads from outside the process, and a test stands a fake in for.
 *
 * <p>The time decides what has expired, come due or gone stale, and is what local times are
 * written in; the ticker measures how long something has taken or been remembered, which a clock
 * that is set forward or back cannot; the origin repository's releases decide whether a newer build
 * is announced; the search service answers {@code websearch}. The program is given the real ones
 * by {@link #ofThisMachine()}. A test gives its own, so that it states the moment it is about
 * rather than waiting for it, and never reaches GitHub or a search service.</p>
 *
 * @param clock    the time; its zone is the one local times are written in
 * @param ticker   what elapsed time is measured on
 * @param releases where the update check asks for the latest release
 * @param search   where {@code websearch} sends its queries
 */
public record Surroundings(Clock clock, Ticker ticker, ReleaseSource releases, WebSearchSource search) {

    /**
     * @param clock    the time; its zone is the one local times are written in
     * @param ticker   what elapsed time is measured on
     * @param releases where the update check asks for the latest release
     * @param search   where {@code websearch} sends its queries
     */
    public Surroundings {
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(ticker, "ticker");
        Objects.requireNonNull(releases, "releases");
        Objects.requireNonNull(search, "search");
    }

    /**
     * The machine's own clock, in its own zone, its monotonic timer, the GitHub API and DuckDuckGo.
     *
     * <p>The zone is the machine's because the logs, the commit messages and the listings write
     * local times; an instant is the same in every zone, so nothing that compares moments is
     * affected by it.</p>
     *
     * @return what the program runs against
     */
    public static Surroundings ofThisMachine() {
        return new Surroundings(Clock.systemDefaultZone(), System::nanoTime, ReleaseSource.origin(),
                                WebSearchSource.duckDuckGo());
    }
}
