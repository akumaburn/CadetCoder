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
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * The configured size limit has to actually limit the size.
 *
 * <p>Every {@code CadetLogger} used to open its own writer on the one configured path and keep its
 * own byte counter, so each of the twenty-one logger names in this codebase counted only the bytes
 * it had written itself. Nobody rotated until their own share crossed the cap, which means the file
 * grew to roughly the cap multiplied by the number of loggers -- and when one of them finally did
 * rotate, it truncated a slot the other twenty were still appending to.</p>
 *
 * <p>So this writes through several logger names at once, which is what the running program does,
 * and then measures the files.</p>
 */
@RunWith (MockitoJUnitRunner.Silent.class)
public class LogRotationBoundsTest {

    private static final int MAX_LOG_SIZE_MB = 1;
    private static final int MAX_LOG_FILES   = 3;
    private static final long CAP_BYTES      = MAX_LOG_SIZE_MB * 1024L * 1024L;

    /** Enough to overrun a 1MB cap several times over, spread across several logger names. */
    private static final int    LINES   = 9_000;
    private static final String PADDING = "x".repeat(400);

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
        when(mockLoggingConfig.getMaxLogSize()).thenReturn(MAX_LOG_SIZE_MB);
        when(mockLoggingConfig.getMaxLogFiles()).thenReturn(MAX_LOG_FILES);

        CadetLogger.reopenLogFile();
    }

    @After
    public void tearDown() throws Exception {
        AdoptedConfiguration.restore(previousConfiguration);
        // Put the shared writer back on the real configured file before leaving.
        CadetLogger.reopenLogFile();

        java.lang.reflect.Field cache = CadetLogger.class.getDeclaredField("loggerCache");
        cache.setAccessible(true);
        ((java.util.Map<?, ?>) cache.get(null)).clear();
    }

    /** @return every rotation slot: {@code cadet.log}, then {@code cadet.1.log}, {@code cadet.2.log}... */
    private List<Path> logFiles() throws IOException {
        try (java.util.stream.Stream<Path> entries = Files.list(logDir)) {
            return entries.filter(path -> path.getFileName().toString().matches("cadet(\\.\\d+)?\\.log"))
                          .collect(Collectors.toList());
        }
    }

    private long totalBytes() throws IOException {
        long total = 0;
        for (Path file : logFiles()) {
            total += Files.size(file);
        }
        return total;
    }

    /**
     * Writes far past the cap through several names, then waits for the last line to land.
     *
     * <p>One writer drains the lines in the order they were logged, so once the last is in a slot
     * every earlier one has been written or rotated away.</p>
     */
    private void floodTheLog() {
        String[] names = {"Rotation.alpha", "Rotation.beta", "Rotation.gamma"};
        for (int line = 0; line < LINES; line++) {
            CadetLogger.getLogger(names[line % names.length])
                       .infoToFile("rotation line " + line + " " + PADDING);
        }

        String last = "rotation line " + (LINES - 1) + " ";
        Await.until("the last line to be written", () -> anySlotContains(last), 30_000);
    }

    private boolean anySlotContains(String text) {
        try {
            for (Path file : logFiles()) {
                if (Files.readString(file).contains(text)) {
                    return true;
                }
            }
            return false;
        } catch (IOException | java.io.UncheckedIOException rotatedWhileRead) {
            return false;
        }
    }

    @Test
    public void noSingleSlotGrowsPastTheConfiguredSize() throws Exception {
        floodTheLog();

        // One line may straddle the threshold, since the check happens after the write.
        long allowance = CAP_BYTES + (PADDING.length() * 4L);
        for (Path file : logFiles()) {
            assertThat(Files.size(file))
                    .as("%s must be bounded by the configured %d MB, whoever wrote into it",
                        file.getFileName(), MAX_LOG_SIZE_MB)
                    .isLessThanOrEqualTo(allowance);
        }
    }

    @Test
    public void theLogNeverOccupiesMoreThanSizeTimesCount() throws Exception {
        floodTheLog();

        long budget = CAP_BYTES * MAX_LOG_FILES + (PADDING.length() * 4L * MAX_LOG_FILES);
        assertThat(totalBytes())
                .as("the whole point of maxLogSize x maxLogFiles is that this is the ceiling")
                .isLessThanOrEqualTo(budget);
    }

    @Test
    public void rotationDoesNotExceedTheConfiguredNumberOfFiles() throws Exception {
        floodTheLog();

        assertThat(logFiles())
                .as("the flood fills every slot, and slots are reused, so the count is bounded too")
                .hasSize(MAX_LOG_FILES);
    }
}
