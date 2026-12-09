package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.LoggingConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Which log file the configuration names, and when it names none that can be used. */
public class LogTargetTest {

    private Configuration               previousConfiguration;
    private Configuration               config;
    private LoggingConfig logging;

    @Before
    public void replaceTheConfiguration() {
        config  = mock(Configuration.class);
        logging = mock(LoggingConfig.class);
        when(config.getLogging()).thenReturn(logging);
        when(logging.getMaxLogSize()).thenReturn(1);
        when(logging.getMaxLogFiles()).thenReturn(2);
        previousConfiguration = AdoptedConfiguration.replaceWith(config);
    }

    @After
    public void restoreTheConfiguration() {
        AdoptedConfiguration.restore(previousConfiguration);
    }

    @Test
    public void aRelativeLogFileIsResolvedAgainstTheBaseDirectory() {
        when(logging.getLogFile()).thenReturn(" logs/cadet.log ");
        when(config.getBaseDir()).thenReturn("/base");

        LogTarget target = LogTarget.fromConfiguration();

        assertThat(target.file()).isEqualTo(Paths.get("/base/logs/cadet.log"));
        assertThat(target.maxSizeBytes()).isEqualTo(1024L * 1024L);
    }

    @Test
    public void aRelativeLogFileWithNoBaseDirectoryNamesNoTarget() {
        when(logging.getLogFile()).thenReturn("cadet.log");
        when(config.getBaseDir()).thenReturn(null);

        assertThat(LogTarget.fromConfiguration()).isNull();
    }

    @Test
    public void aPathTheFileSystemCannotRepresentNamesNoTarget() {
        when(logging.getLogFile()).thenReturn("bad\u0000name.log");
        when(config.getBaseDir()).thenReturn("/base");

        assertThat(LogTarget.fromConfiguration()).isNull();
    }

    @Test
    public void aConfigurationNotYetHandedOverNamesNoTarget() {
        AdoptedConfiguration.replaceWith(null);

        assertThat(LogTarget.fromConfiguration()).isNull();
    }

    @Test
    public void rotationWrapsWithinTheConfiguredNumberOfFiles() {
        when(logging.getLogFile()).thenReturn("/base/cadet.log");

        LogTarget target = LogTarget.fromConfiguration();

        assertThat(target.slot(1)).isEqualTo(Paths.get("/base/cadet.1.log"));
        assertThat(target.nextSlot(1)).isZero();
    }
}
