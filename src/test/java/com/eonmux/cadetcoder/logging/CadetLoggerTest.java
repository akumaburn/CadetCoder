package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.LoggingConfig;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.testing.Await;
import com.eonmux.cadetcoder.config.Configuration;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.lang.reflect.Field;
import java.nio.file.*;

import static org.junit.Assert.*;
import static org.mockito.Mockito.when;
import static com.eonmux.cadetcoder.testsupport.ConsoleAssertions.assertError;

@RunWith (MockitoJUnitRunner.Silent.class)
public class CadetLoggerTest {


    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Mock
    private Configuration mockConfiguration;

    @Mock
    private LoggingConfig mockLoggingConfig;

    @Mock
    private UiConfig mockUiConfig;

    private ByteArrayOutputStream       errContent;
    private PrintStream                 originalErr;
    private Path                        testLogDir;
    private Configuration previousConfiguration;

    @Before
    public void setUp() throws Exception {
        // Capture System.err
        errContent  = new ByteArrayOutputStream();
        originalErr = System.err;
        System.setErr(new PrintStream(errContent));

        testLogDir = folder.getRoot().toPath();

        // Setup mocks
        previousConfiguration = AdoptedConfiguration.replaceWith(mockConfiguration);
        when(mockConfiguration.getLogging()).thenReturn(mockLoggingConfig);
        when(mockConfiguration.getUi()).thenReturn(mockUiConfig);
        when(mockConfiguration.getBaseDir()).thenReturn(testLogDir.toString());

        // Default logging config
        when(mockLoggingConfig.getLogFile()).thenReturn("logs/cadet.log");
        when(mockLoggingConfig.getMaxLogSize()).thenReturn(10); // 10MB
        when(mockLoggingConfig.getMaxLogFiles()).thenReturn(5);
        when(mockLoggingConfig.isDebugEnabled()).thenReturn(true);
        when(mockLoggingConfig.isConsoleLoggingEnabled()).thenReturn(true);
        when(mockUiConfig.getVerbosityLevel()).thenReturn(UiConfig.VERBOSITY.VERBOSE.ordinal());

        // The log file has one writer for the whole process, and it resolved its destination from
        // whatever configuration was live when the first line was logged. Installing a mocked
        // configuration is a configuration change, so it is announced the same way a `config
        // logging.logFile` would be.
        CadetLogger.reopenLogFile();
    }

    @After
    public void tearDown() throws Exception {
        // Restore System.err
        System.setErr(originalErr);

        // Close static mock
        AdoptedConfiguration.restore(previousConfiguration);

        // With the mock gone, point the shared writer back at the real configured file so the next
        // test does not find its log lines in this test's deleted temp directory.
        CadetLogger.reopenLogFile();

        // Clean up logger cache
        Field loggerCacheField = CadetLogger.class.getDeclaredField("loggerCache");
        loggerCacheField.setAccessible(true);
        ((java.util.concurrent.ConcurrentHashMap) loggerCacheField.get(null)).clear();
    }

    @Test
    public void testGetLoggerWithClass() {
        CadetLogger logger1 = CadetLogger.getLogger(CadetLoggerTest.class);
        CadetLogger logger2 = CadetLogger.getLogger(CadetLoggerTest.class);

        assertNotNull(logger1);
        assertNotNull(logger2);
        // Should return the same instance for the same class (singleton behavior)
        assertSame(logger1, logger2);
    }

    @Test
    public void testGetLoggerWithString() {
        CadetLogger logger1 = CadetLogger.getLogger("TestLogger");
        CadetLogger logger2 = CadetLogger.getLogger("TestLogger");

        assertNotNull(logger1);
        assertNotNull(logger2);
        // Should return the same instance for the same name (singleton behavior)
        assertSame(logger1, logger2);
    }

    @Test
    public void testErrorLogging() {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.error("Test error message");

        String output = errContent.toString();
        // Asserted by classification rather than by the marker literal: the console picks its
        // markers from Glyphs.system(), so the exact character depends on the terminal encoding.
        assertError(output, "Test error message");
    }

    @Test
    public void testErrorLoggingWithThrowable() {
        CadetLogger logger        = CadetLogger.getLogger(CadetLoggerTest.class);
        Exception   testException = new RuntimeException("Test exception");

        logger.error("Error occurred", testException);

        String output = errContent.toString();
        assertError(output, "Error occurred: Test exception");
        // The exception TYPE stays on the console line. The stack trace that used to carry it now
        // goes only to the log file (asserted by testErrorLoggingWithThrowableWritesStackTraceToLogFile),
        // because dumping forty Java frames over the one useful sentence is not a report.
        assertTrue(output.contains("RuntimeException"));
        assertFalse("the stack trace must not reach the console",
                    output.contains("at com.eonmux.cadetcoder.logging.CadetLoggerTest"));
    }

    @Test
    public void testErrorLoggingWritesToLogFile() throws Exception {
        // ERROR used to be the one level that never reached the rotating log file, so the file
        // you would read to diagnose a failure contained everything except the failure.
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.error("Error that must reach the log file");

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"),
                                             "Error that must reach the log file");
        assertTrue("Log entry should be recorded at ERROR level", content.contains("ERROR"));
        // Console behaviour for direct callers is unchanged.
        assertError(errContent.toString(), "Error that must reach the log file");
    }

    @Test
    public void testErrorLoggingWithThrowableWritesStackTraceToLogFile() throws Exception {
        CadetLogger logger        = CadetLogger.getLogger(CadetLoggerTest.class);
        Exception   testException = new IllegalStateException("Boom in the file");

        logger.error("Throwable that must reach the log file", testException);

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"),
                                             "Throwable that must reach the log file");
        assertTrue("Log entry should be recorded at ERROR level", content.contains("ERROR"));
        assertTrue("Throwable message should be recorded", content.contains("Boom in the file"));
        assertTrue("Exception type should be recorded", content.contains("IllegalStateException"));
        assertTrue("Stack trace frames should be recorded",
                   content.contains("at com.eonmux.cadetcoder.logging.CadetLoggerTest"));
    }

    @Test
    public void testErrorLoggingWithNullThrowableWritesToLogFile() throws Exception {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        // A null throwable delegates to the message-only variant; it must still reach the file.
        logger.error("Null throwable still logged", null);

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"),
                                             "Null throwable still logged");
        assertTrue(content.contains("ERROR"));
        assertError(errContent.toString(), "Null throwable still logged");
    }

    @Test
    public void testErrorToFileWritesFileOnly() throws Exception {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.errorToFile("File only error");

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "File only error");
        assertTrue("Log entry should be recorded at ERROR level", content.contains("ERROR"));
        // Nothing may be echoed to the console: no "✗" line and no SLF4J event at all.
        String consoleOutput = errContent.toString();
        assertFalse("errorToFile must not print to the console", consoleOutput.contains("File only error"));
        assertFalse(consoleOutput.contains("✗"));
    }

    @Test
    public void testWarnToFileWritesFileOnly() throws Exception {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.warnToFile("File only warning");

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "File only warning");
        assertTrue("Log entry should be recorded at WARN level", content.contains("WARN"));
        assertFalse("warnToFile must not print to the console",
                    errContent.toString().contains("File only warning"));
    }

    @Test
    public void testInfoToFileWritesFileOnly() throws Exception {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.infoToFile("File only info");

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "File only info");
        assertTrue("Log entry should be recorded at INFO level", content.contains("INFO"));
        assertFalse("infoToFile must not print to the console",
                    errContent.toString().contains("File only info"));
    }

    /**
     * Waits for the asynchronous logger thread to flush an entry containing the given fragment.
     *
     * @return the full log file content once the fragment is present
     */
    private static String awaitLogFileContent(Path logFile, String expectedFragment) throws IOException {
        Await.until("log file " + logFile + " to contain \"" + expectedFragment + "\"",
                    () -> readOrEmpty(logFile).contains(expectedFragment));
        return new String(Files.readAllBytes(logFile));
    }

    private static String readOrEmpty(Path logFile) {
        try {
            return Files.exists(logFile) ? new String(Files.readAllBytes(logFile)) : "";
        } catch (IOException e) {
            return "";
        }
    }

    @Test
    public void testWarnLogging() throws Exception {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.warn("Test warning message");

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "Test warning message");
        assertTrue(content.contains("WARN"));
    }

    @Test
    public void testInfoLogging() throws Exception {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.info("Test info message");

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "Test info message");
        assertTrue(content.contains("INFO"));
    }

    @Test
    public void testDebugLogging() throws Exception {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.debug("Test debug message");

        // Should also output to console when verbose mode is on
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("[DEBUG]"));
        assertTrue(consoleOutput.contains("Test debug message"));

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "Test debug message");
        assertTrue(content.contains("DEBUG"));
    }

    @Test
    public void testDebugLoggingDisabled() {
        when(mockLoggingConfig.isDebugEnabled()).thenReturn(false);
        when(mockLoggingConfig.isConsoleLoggingEnabled()).thenReturn(false);

        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);
        logger.debug("Test debug message");

        // Should not output to console when debug is disabled
        String consoleOutput = errContent.toString();
        assertFalse(consoleOutput.contains("[DEBUG]"));
    }

    /** A trace line is recorded at the one level that asks for trace lines. */
    @Test
    public void testTraceLogging() throws Exception {
        when(mockLoggingConfig.getLevel()).thenReturn("TRACE");
        CadetLogger.reopenLogFile();
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        logger.trace("Test trace message");

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "Test trace message");
        assertTrue(content.contains("TRACE"));
    }

    @Test
    public void testIsDebugEnabled() {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        // Answered by the SLF4J logger of the same name, whose level is SLF4J's configuration.
        assertEquals(LoggerFactory.getLogger(CadetLoggerTest.class).isDebugEnabled(),
                     logger.isDebugEnabled());
    }

    @Test
    public void testIsTraceEnabled() {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        // Answered by the SLF4J logger of the same name, whose level is SLF4J's configuration.
        assertEquals(LoggerFactory.getLogger(CadetLoggerTest.class).isTraceEnabled(),
                     logger.isTraceEnabled());
    }

    @Test
    public void testLoggingWithoutConfiguration() {
        when(mockConfiguration.getLogging()).thenReturn(null);

        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        // Should still work for console logging
        logger.error("Error without config");

        String output = errContent.toString();
        assertTrue(output.contains("✗ Error without config"));
    }

    @Test
    public void testLogFileCreationFailure() {
        // Set invalid log file path
        when(mockLoggingConfig.getLogFile()).thenReturn("/invalid/path/that/does/not/exist/cadet.log");
        CadetLogger.reopenLogFile();

        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);

        // Should still work for console logging even if file logging fails
        logger.error("Error message");

        String output = errContent.toString();
        assertTrue(output.contains("Failed to open log file"));
        assertTrue(output.contains("✗ Error message"));
    }

    /**
     * {@code config logging.logFile <path>} must take effect on the next line.
     *
     * <p>The destination is resolved once, by whichever call logged first. Before it was announced,
     * a user who redirected their log was told the setting had been saved while every subsequent
     * line kept going to the old file.</p>
     */
    @Test
    public void testReopenRedirectsToTheNewlyConfiguredFile() throws Exception {
        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);
        logger.infoToFile("Before the redirect");
        awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "Before the redirect");

        when(mockLoggingConfig.getLogFile()).thenReturn("logs/redirected.log");
        CadetLogger.reopenLogFile();

        logger.infoToFile("After the redirect");

        Path redirected = testLogDir.resolve("logs/redirected.log");
        assertTrue("The redirected line must reach the newly configured file",
                   awaitLogFileContent(redirected, "After the redirect").contains("After the redirect"));
        assertFalse("The old file must not still be receiving lines",
                    new String(Files.readAllBytes(testLogDir.resolve("logs/cadet.log")))
                            .contains("After the redirect"));
    }

    @Test
    public void testLogEntryFormatting() throws Exception {
        CadetLogger logger = CadetLogger.getLogger("TestLogger");

        logger.info("Formatted message");

        String content = awaitLogFileContent(testLogDir.resolve("logs/cadet.log"), "Formatted message");
        // Check format includes timestamp, thread, level, logger name, and message
        assertTrue(content.matches("(?s).*\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}.*"));
        assertTrue(content.contains("INFO"));
        assertTrue(content.contains("TestLogger"));
    }

    @Test
    public void testConcurrentLogging() throws Exception {
        final CadetLogger logger            = CadetLogger.getLogger(CadetLoggerTest.class);
        final int         threadCount       = 10;
        final int         messagesPerThread = 10;

        Thread[] threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            threads[i] = new Thread(() -> {
                for (int j = 0; j < messagesPerThread; j++) {
                    logger.info("Thread " + threadId + " message " + j);
                }
            });
        }

        // Start all threads
        for (Thread thread : threads) {
            thread.start();
        }

        // Wait for all threads to complete
        for (Thread thread : threads) {
            thread.join();
        }

        // Verify all messages were logged
        Path logFile = testLogDir.resolve("logs/cadet.log");
        for (int i = 0; i < threadCount; i++) {
            for (int j = 0; j < messagesPerThread; j++) {
                String message = "Thread " + i + " message " + j;
                assertTrue(awaitLogFileContent(logFile, message).contains(message));
            }
        }
    }

    @Test
    public void testAbsolutePathLogFile() throws Exception {
        Path absolutePath = testLogDir.resolve("absolute-test.log");
        when(mockLoggingConfig.getLogFile()).thenReturn(absolutePath.toString());
        CadetLogger.reopenLogFile();

        CadetLogger logger = CadetLogger.getLogger(CadetLoggerTest.class);
        logger.info("Test with absolute path");

        // An absolute setting is used as it stands, not resolved under the base directory.
        assertTrue(awaitLogFileContent(absolutePath, "Test with absolute path").contains("INFO"));
    }

    /** Differently-named loggers share one file, and each line still says which one wrote it. */
    @Test
    public void testEveryLoggerNameReachesTheOneSharedFile() throws Exception {
        CadetLogger.getLogger("QueueTest.alpha").infoToFile("line from alpha");
        CadetLogger.getLogger("QueueTest.beta").infoToFile("line from beta");

        Path   logFile  = testLogDir.resolve("logs/cadet.log");
        String contents = awaitLogFileContent(logFile, "line from beta");

        assertTrue("alpha's line must be in the shared file", contents.contains("line from alpha"));
        assertTrue("the writing logger must still be identifiable",
                   contents.contains("QueueTest.alpha"));
        assertTrue("the writing logger must still be identifiable",
                   contents.contains("QueueTest.beta"));
    }
}