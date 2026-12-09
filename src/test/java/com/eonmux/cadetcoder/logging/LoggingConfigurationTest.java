package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.LoggingConfig;
import com.eonmux.cadetcoder.config.UiConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A configuration that has not been handed over yet is an answer the loggers can act on. */
public class LoggingConfigurationTest {

    private Configuration previousConfiguration;

    @Before
    public void rememberTheAdoptedConfiguration() {
        previousConfiguration = LoggingConfiguration.current().orElse(null);
    }

    @After
    public void restoreTheAdoptedConfiguration() {
        AdoptedConfiguration.restore(previousConfiguration);
    }

    private static Configuration configuration(LoggingConfig logging, UiConfig ui) {
        Configuration config = mock(Configuration.class);
        when(config.getLogging()).thenReturn(logging);
        when(config.getUi()).thenReturn(ui);
        return config;
    }

    private static UiConfig verbosity(UiConfig.VERBOSITY level) {
        UiConfig ui = mock(UiConfig.class);
        when(ui.getVerbosityLevel()).thenReturn(level.ordinal());
        return ui;
    }

    @Test
    public void aConfigurationNotYetHandedOverIsEmpty() {
        AdoptedConfiguration.replaceWith(null);

        assertThat(LoggingConfiguration.current()).isEmpty();
    }

    @Test
    public void anAdoptedConfigurationIsReturned() {
        Configuration config = configuration(null, null);
        LoggingConfiguration.adopt(config);

        assertThat(LoggingConfiguration.current()).containsSame(config);
    }

    @Test
    public void noUiSectionIsNotVerbose() {
        assertThat(LoggingConfiguration.isVerbose(configuration(null, null))).isFalse();
    }

    @Test
    public void verboseOutputIsVerbose() {
        Configuration config = configuration(null, verbosity(UiConfig.VERBOSITY.VERBOSE));

        assertThat(LoggingConfiguration.isVerbose(config)).isTrue();
    }

    @Test
    public void linesAreEchoedOnlyWithConsoleLoggingAndVerboseOutput() {
        LoggingConfig consoleLogging = mock(LoggingConfig.class);
        when(consoleLogging.isConsoleLoggingEnabled()).thenReturn(true);

        assertThat(LoggingConfiguration.echoesToConsole(
                configuration(consoleLogging, verbosity(UiConfig.VERBOSITY.VERBOSE)))).isTrue();
        assertThat(LoggingConfiguration.echoesToConsole(
                configuration(consoleLogging, verbosity(UiConfig.VERBOSITY.NORMAL)))).isFalse();
        assertThat(LoggingConfiguration.echoesToConsole(
                configuration(null, verbosity(UiConfig.VERBOSITY.VERBOSE)))).isFalse();
    }

    @Test
    public void debuggingIsAskedForOnlyByTheLoggingSection() {
        LoggingConfig debugging = mock(LoggingConfig.class);
        when(debugging.isDebugEnabled()).thenReturn(true);

        assertThat(LoggingConfiguration.asksForDebug(configuration(debugging, null))).isTrue();
        assertThat(LoggingConfiguration.asksForDebug(configuration(null, null))).isFalse();
    }
}
