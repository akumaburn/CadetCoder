package com.eonmux.cadetcoder.agents;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.config.PerformanceConfig;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How many workers run at once is what the user configured.
 *
 * <p><b>The defect</b>: {@code performance.threads} and {@code performance.parallelProcessing} were
 * settable through {@code cadet config}, listed back by it, and documented -- and nothing read
 * either. The one knob that did work was an undocumented system property, {@code
 * cadet.workers.concurrency}, which is reachable only by editing a launcher script. So the user was
 * offered a setting that did nothing and not offered the setting that did something.</p>
 */
public class TheConfiguredThreadCountIsTheOneThatIsUsedTest {

    @Before
    public void setUp() {
        System.clearProperty(WorkerPool.CONCURRENCY_PROPERTY);
    }

    @After
    public void tearDown() {
        System.clearProperty(WorkerPool.CONCURRENCY_PROPERTY);
    }

    private int concurrencyWith(int threads, boolean parallel) {
        PerformanceConfig performance = new PerformanceConfig();
        performance.setThreads(threads);
        performance.setParallelProcessing(parallel);
        // Only how many run at once is asked, so no worker runs and no scope of one ever ends.
        return new WorkerPool(performance, scope -> { }, ManualTicker.standing()).concurrency();
    }

    @Test
    public void theConfiguredNumberIsHowManyRunAtOnce() {
        assertThat(concurrencyWith(5, true)).isEqualTo(5);
        assertThat(concurrencyWith(1, true)).isEqualTo(1);
    }

    @Test
    public void turningParallelProcessingOffRunsThemOneAtATime() {
        assertThat(concurrencyWith(8, false))
                .as("the setting is the whole of what it says: nothing runs alongside anything")
                .isEqualTo(1);
    }

    @Test
    public void anImpossibleNumberIsBroughtBackInsideTheRangeRatherThanUsed() {
        assertThat(concurrencyWith(0, true))
                .as("zero workers would run nothing at all")
                .isEqualTo(1);
        assertThat(concurrencyWith(-3, true)).isEqualTo(1);
        assertThat(concurrencyWith(500, true))
                .as("above the ceiling workers only starve each other")
                .isEqualTo(WorkerPool.MAX_CONCURRENCY);
    }

    @Test
    public void thePropertyStillOverridesTheFileForOneRun() {
        System.setProperty(WorkerPool.CONCURRENCY_PROPERTY, "2");

        assertThat(concurrencyWith(7, true)).isEqualTo(2);
    }

    @Test
    public void theShippedDefaultIsWhatTheToolUsedToRunAtAnyway() {
        assertThat(new PerformanceConfig().getThreads())
                .isEqualTo(WorkerPool.DEFAULT_CONCURRENCY);
    }
}
