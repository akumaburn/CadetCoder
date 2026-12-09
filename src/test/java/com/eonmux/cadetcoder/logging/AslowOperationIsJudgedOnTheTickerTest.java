package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ui.ThemedLogConsole;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An operation traced from start to end is called slow by how long it took on a monotonic source.
 *
 * <p>Past the slow-operation threshold, verbose output warns about the operation. Measured on the
 * wall clock, a step of the system clock while it ran would warn about a quick operation or stay
 * silent about a slow one.</p>
 */
public class AslowOperationIsJudgedOnTheTickerTest {

    private Configuration         previousConfiguration;
    private PrintStream           originalOut;
    private ByteArrayOutputStream out;

    @Before
    public void traceVerboselyToACapturedConsole() {
        UiConfig ui = mock(UiConfig.class);
        when(ui.getVerbosityLevel()).thenReturn(UiConfig.VERBOSITY.VERBOSE.ordinal());
        Configuration config = mock(Configuration.class);
        when(config.getUi()).thenReturn(ui);
        previousConfiguration = AdoptedConfiguration.replaceWith(config);

        originalOut = System.out;
        out         = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        LoggingConfiguration.bindConsole(new ThemedLogConsole());
    }

    @After
    public void restore() {
        System.setOut(originalOut);
        LoggingConfiguration.reset();
        AdoptedConfiguration.restore(previousConfiguration);
    }

    /**
     * Traces one operation that takes the time given on the ticker, and ends well.
     *
     * @param took how far the ticker moves between the start and the end
     * @return what the console showed
     */
    private String tracedTaking(Duration took) {
        ManualTicker ticker = ManualTicker.standing();
        ObservabilityLogger.OperationTrace trace =
                ObservabilityLogger.forComponent("ticker-test").startTrace("indexing", ticker);
        ticker.advance(took);
        trace.success("done");
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    public void anOperationPastTheThresholdIsCalledSlow() {
        assertThat(tracedTaking(Duration.ofMillis(2_500))).contains("] indexing (2500ms)");
    }

    @Test
    public void anOperationWithinTheThresholdIsNotCalledSlow() {
        assertThat(tracedTaking(Duration.ofMillis(1_000))).doesNotContain("] indexing (");
    }
}
