package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A file grep took long to search is named in the performance log, and how long it took is read
 * on the run's ticker.
 *
 * <p>The threshold decides what the log says, so it has to be measured on a source that only moves
 * forward with time. On the wall clock, a step of the system clock in the middle of one file -- an
 * NTP correction, a suspend and resume -- would name a fast file as slow, or a slow one as
 * nothing.</p>
 */
public class AslowFileIsJudgedOnTheTickerTest {

    @Rule
    public TemporaryFolder projectFolder = new ProjectFolder();

    /** A command support that keeps what was logged as a performance figure. */
    private static final class PerformanceLog extends LoggingCommandSupport {
        private final List<String> named = new ArrayList<>();

        @Override
        protected void logPerformance(String operation, long durationMs) {
            named.add(operation + " " + durationMs + "ms");
        }
    }

    /**
     * Searches the project folder, with each reading of the ticker a step after the one before.
     *
     * @param step how much time passes between one reading of the ticker and the next
     * @return what the search named in the performance log
     */
    private List<String> searchedWithEachReadingApart(Duration step) throws IOException {
        Path root = projectFolder.getRoot().toPath().toRealPath();
        Files.writeString(root.resolve("notes.txt"), "a needle in a haystack\n");

        SecurityValidator rules  = TestServices.create().services().safeguards().rules();
        ProjectTreeWalk   walk   = new ProjectTreeWalk(new Configuration().getIndexing());
        FileAccess        access = new FileAccess(rules, walk);
        PerformanceLog    log    = new PerformanceLog();
        GrepSearch        search = new GrepSearch(
                new GrepScope(root, Integer.MAX_VALUE, null, null, null),
                new GrepMatching(false, false, false, GrepContext.NONE), access,
                new GrepSearch.Caller(() -> false, log, ManualTicker.ticking(step)));

        assertThat(search.matches(Pattern.compile("needle"))).hasSize(1);
        return log.named;
    }

    @Test
    public void aFileThatTookLongerThanTheThresholdIsNamed() throws IOException {
        assertThat(searchedWithEachReadingApart(Duration.ofMillis(20)))
                .containsExactly("File search: notes.txt 20ms");
    }

    @Test
    public void aFileSearchedWithinTheThresholdIsNotNamed() throws IOException {
        assertThat(searchedWithEachReadingApart(Duration.ofMillis(10))).isEmpty();
    }
}
