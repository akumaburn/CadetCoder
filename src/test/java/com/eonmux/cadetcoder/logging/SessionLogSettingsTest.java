package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.LoggingConfig;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What the session log is held to, read from the logging settings with the defaults filled in. */
public class SessionLogSettingsTest {

    private static final long MEGABYTE = 1024L * 1024L;

    @Test
    public void noLoggingSectionMeansEveryDefault() {
        SessionLogSettings settings = SessionLogSettings.from(null);

        assertThat(settings).isEqualTo(new SessionLogSettings(true, true, 50 * MEGABYTE, 20));
    }

    @Test
    public void configuredValuesAreTakenAsTheyAre() {
        LoggingConfig logging = mock(LoggingConfig.class);
        when(logging.isSessionLoggingEnabled()).thenReturn(false);
        when(logging.isStructuredLogging()).thenReturn(false);
        when(logging.getMaxSessionLogSize()).thenReturn(3);
        when(logging.getMaxSessionLogs()).thenReturn(7);

        SessionLogSettings settings = SessionLogSettings.from(logging);

        assertThat(settings).isEqualTo(new SessionLogSettings(false, false, 3 * MEGABYTE, 7));
    }

    @Test
    public void limitsThatAreNotPositiveFallBackToTheDefaults() {
        LoggingConfig logging = mock(LoggingConfig.class);
        when(logging.isSessionLoggingEnabled()).thenReturn(true);
        when(logging.isStructuredLogging()).thenReturn(true);
        when(logging.getMaxSessionLogSize()).thenReturn(0);
        when(logging.getMaxSessionLogs()).thenReturn(-1);

        SessionLogSettings settings = SessionLogSettings.from(logging);

        assertThat(settings.maxBytes()).isEqualTo(50 * MEGABYTE);
        assertThat(settings.maxSessionLogs()).isEqualTo(20);
    }
}
