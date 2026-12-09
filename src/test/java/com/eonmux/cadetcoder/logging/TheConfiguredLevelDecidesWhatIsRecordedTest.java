package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.LoggingConfig;

import com.eonmux.cadetcoder.testing.Await;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * {@code logging.level} decides what reaches the log file.
 *
 * <p><b>The defect</b>: the setting existed, was documented as "DEBUG, INFO, WARN, ERROR",
 * defaulted to INFO, was settable from {@code /config} -- and nothing anywhere read it. Every line
 * every logger produced went to the file whatever it said, so a user who set
 * {@code logging.level ERROR} to quieten a noisy log was told the setting was saved and got exactly
 * the same log as before.</p>
 */
@RunWith (MockitoJUnitRunner.Silent.class)
public class TheConfiguredLevelDecidesWhatIsRecordedTest {

    @Mock private Configuration               mockConfiguration;
    @Mock private LoggingConfig mockLoggingConfig;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Path          logDir;
    private Configuration previousConfiguration;

    @Before
    public void setUp() throws Exception {
        logDir = folder.getRoot().toPath();

        previousConfiguration = AdoptedConfiguration.replaceWith(mockConfiguration);
        when(mockConfiguration.getLogging()).thenReturn(mockLoggingConfig);
        when(mockConfiguration.getBaseDir()).thenReturn(logDir.toString());
        when(mockLoggingConfig.getLogFile()).thenReturn("cadet.log");
        when(mockLoggingConfig.getMaxLogSize()).thenReturn(10);
        when(mockLoggingConfig.getMaxLogFiles()).thenReturn(5);
    }

    @After
    public void tearDown() throws Exception {
        AdoptedConfiguration.restore(previousConfiguration);
        CadetLogger.reopenLogFile();

        java.lang.reflect.Field cache = CadetLogger.class.getDeclaredField("loggerCache");
        cache.setAccessible(true);
        ((java.util.Map<?, ?>) cache.get(null)).clear();
    }

    /**
     * Logs one line at each level and returns what the file says once the last of them is in it.
     *
     * <p>One writer drains the lines in the order they were logged, so once the error line -- the
     * last, and recorded at every level -- is in the file, any line that was going to be is too.</p>
     */
    private String logAtEveryLevelWith(String configuredLevel) throws Exception {
        when(mockLoggingConfig.getLevel()).thenReturn(configuredLevel);
        CadetLogger.reopenLogFile();

        CadetLogger logger = CadetLogger.getLogger("LevelTest");
        logger.trace("a-trace-line");
        logger.debug("a-debug-line");
        logger.infoToFile("an-info-line");
        logger.warnToFile("a-warn-line");
        logger.errorToFile("an-error-line");

        Path file = logDir.resolve("cadet.log");
        Await.until("the error line to reach " + file, () -> readOrEmpty(file).contains("an-error-line"));
        return Files.readString(file);
    }

    private static String readOrEmpty(Path file) {
        try {
            return Files.exists(file) ? Files.readString(file) : "";
        } catch (IOException e) {
            return "";
        }
    }

    @Test
    public void atWarnOnlyWarningsAndErrorsAreWritten() throws Exception {
        String written = logAtEveryLevelWith("WARN");

        assertThat(written).contains("a-warn-line").contains("an-error-line");
        assertThat(written)
                .as("everything below the configured level is not recorded")
                .doesNotContain("a-trace-line")
                .doesNotContain("a-debug-line")
                .doesNotContain("an-info-line");
    }

    @Test
    public void atDebugEverythingFromDebugUpIsWritten() throws Exception {
        String written = logAtEveryLevelWith("DEBUG");

        assertThat(written)
                .contains("a-debug-line")
                .contains("an-info-line")
                .contains("a-warn-line")
                .contains("an-error-line");
        assertThat(written)
                .as("TRACE is below DEBUG")
                .doesNotContain("a-trace-line");
    }

    /** An unreadable setting leaves logging as it was rather than silencing it. */
    @Test
    public void anUnrecognisedLevelRecordsEverythingFromTheDefaultUp() throws Exception {
        String written = logAtEveryLevelWith("not-a-level");

        assertThat(written).contains("an-info-line").contains("an-error-line");
    }
}
