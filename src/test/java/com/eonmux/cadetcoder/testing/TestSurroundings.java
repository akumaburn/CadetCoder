package com.eonmux.cadetcoder.testing;

import com.eonmux.cadetcoder.Surroundings;
import com.eonmux.cadetcoder.build.ReleaseSource;
import com.eonmux.cadetcoder.commands.WebSearchSource;
import com.eonmux.cadetcoder.util.Ticker;

import java.io.IOException;
import java.time.Clock;

/**
 * Surroundings for a test: nothing outside the machine is reached.
 *
 * <p>The origin repository has no release to offer, and a web search fails as a search does when
 * the service cannot be reached. A test about either stands in an answer of its own; every other
 * test is kept from reaching GitHub or a search service by accident -- through the start-up update
 * notice, say, which a whole run of the program asks for.</p>
 */
public final class TestSurroundings {

    /** What a search answers when the test did not say what it should find. */
    public static final String NO_SEARCH = "no search service is reachable from a test";

    private TestSurroundings() {
    }

    /** @return the machine's clock and timer, with no releases and no search service */
    public static Surroundings offline() {
        return at(Clock.systemDefaultZone(), System::nanoTime);
    }

    /**
     * @param clock the time the run reads
     * @return that clock and a ticker that stands still, with no releases and no search service
     */
    public static Surroundings at(Clock clock) {
        return at(clock, ManualTicker.standing());
    }

    /**
     * @param clock  the time the run reads
     * @param ticker what the run measures elapsed time on
     * @return that clock and ticker, with no releases and no search service
     */
    public static Surroundings at(Clock clock, Ticker ticker) {
        return new Surroundings(clock, ticker, ReleaseSource.Answer::none, unreachableSearch());
    }

    /**
     * @param search what answers the run's web searches
     * @return the machine's clock and timer, no releases, and that search service
     */
    public static Surroundings searchingWith(WebSearchSource search) {
        return new Surroundings(Clock.systemDefaultZone(), System::nanoTime, ReleaseSource.Answer::none,
                                search);
    }

    /**
     * @param releases what the origin repository answers
     * @param clock    the time the run reads
     * @return those releases at that time, a ticker that stands still, and no search service
     */
    public static Surroundings releasing(ReleaseSource releases, Clock clock) {
        return new Surroundings(clock, ManualTicker.standing(), releases, unreachableSearch());
    }

    private static WebSearchSource unreachableSearch() {
        return query -> {
            throw new IOException(NO_SEARCH);
        };
    }
}
