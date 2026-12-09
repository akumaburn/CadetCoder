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

import java.io.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.*;

import static org.junit.Assert.*;
import static org.mockito.Mockito.when;

@RunWith (MockitoJUnitRunner.class)
public class DebugLoggerTest {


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
        when(mockLoggingConfig.isDebugEnabled()).thenReturn(true);
        when(mockLoggingConfig.isConsoleLoggingEnabled()).thenReturn(true);
        when(mockUiConfig.getVerbosityLevel()).thenReturn(UiConfig.VERBOSITY.VERBOSE.ordinal());

        // Reset singleton instance
        Field instanceField = DebugLogger.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, null);
    }

    @After
    public void tearDown() throws Exception {
        // Restore System.err
        System.setErr(originalErr);

        // Clean up singleton instance and shutdown
        DebugLogger instance = DebugLogger.getInstance();
        if (instance != null) {
            Method shutdownMethod = DebugLogger.class.getDeclaredMethod("shutdown");
            shutdownMethod.setAccessible(true);
            shutdownMethod.invoke(instance);
        }

        // Close static mock
        AdoptedConfiguration.restore(previousConfiguration);

        // Clean up singleton instance
        Field instanceField = DebugLogger.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, null);
    }

    @Test
    public void testSingletonInstance() {
        DebugLogger logger1 = DebugLogger.getInstance();
        DebugLogger logger2 = DebugLogger.getInstance();

        assertNotNull(logger1);
        assertNotNull(logger2);
        assertSame(logger1, logger2);
    }

    @Test
    public void testDebugEnabledConfiguration() {
        DebugLogger logger = DebugLogger.getInstance();
        assertTrue(logger.isDebugEnabled());
    }

    @Test
    public void testDebugDisabledConfiguration() throws Exception {
        // Reset instance
        Field instanceField = DebugLogger.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, null);

        when(mockLoggingConfig.isDebugEnabled()).thenReturn(false);

        DebugLogger logger = DebugLogger.getInstance();
        assertFalse(logger.isDebugEnabled());
    }

    @Test
    public void testTraceLogging() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.trace("TestSource", "Test trace message");

        // Wait for async logging
        Await.until("the async logger to write TRACE",
                    () -> errContent.toString().contains("TRACE"));

        // Check console output
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("TRACE"));
        assertTrue(consoleOutput.contains("TestSource"));
        assertTrue(consoleOutput.contains("Test trace message"));

        // Check log file
        assertLogFileContains("TRACE", "TestSource", "Test trace message");
    }

    /**
     * Waits for the log FILE to carry each string, then asserts it.
     *
     * <p>The console and the file are separate sinks: the console line is printed by the caller,
     * the file line later by the writer thread. Waiting on the console says nothing about the file,
     * so reading the file once here was a race that only showed up under load.</p>
     */
    private void assertLogFileContains(String... expectedStrings) {
        for (String expected : expectedStrings) {
            Await.until("the debug log file to contain " + expected,
                        () -> debugFileContent().contains(expected));
        }
        String content = debugFileContent();
        for (String expected : expectedStrings) {
            assertTrue("Log file should contain: " + expected, content.contains(expected));
        }
    }

    private Path debugDir() {
        return testLogDir.resolve("logs").resolve("debug");
    }

    /** @return the files of this run's debug log; none while the directory does not exist yet */
    private java.util.List<Path> debugFiles() {
        if (!Files.exists(debugDir())) {
            return java.util.List.of();
        }
        try (java.util.stream.Stream<Path> files = Files.list(debugDir())) {
            return files.filter(p -> p.getFileName().toString().startsWith("debug_")).toList();
        } catch (IOException e) {
            return java.util.List.of();
        }
    }

    /** @return the first debug log file's content, or empty when it does not exist yet */
    private String debugFileContent() {
        java.util.List<Path> files = debugFiles();
        try {
            return files.isEmpty() ? "" : new String(Files.readAllBytes(files.get(0)));
        } catch (IOException e) {
            return "";
        }
    }

    @Test
    public void testDebugLogging() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.debug("TestSource", "Test debug message");

        // Wait for async logging
        Await.until("the async logger to write DEBUG",
                    () -> errContent.toString().contains("DEBUG"));

        // Check console output
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("DEBUG"));
        assertTrue(consoleOutput.contains("TestSource"));
        assertTrue(consoleOutput.contains("Test debug message"));

        // Check log file
        assertLogFileContains("DEBUG", "TestSource", "Test debug message");
    }

    @Test
    public void testDebugLoggingWithThrowable() throws Exception {
        DebugLogger logger        = DebugLogger.getInstance();
        Exception   testException = new RuntimeException("Test exception");

        logger.debug("TestSource", "Debug with exception", testException);

        // Wait for async logging
        Await.until("the async logger to write DEBUG",
                    () -> errContent.toString().contains("DEBUG"));

        // Check console output
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("DEBUG"));
        assertTrue(consoleOutput.contains("TestSource"));
        assertTrue(consoleOutput.contains("Debug with exception"));
        assertTrue(consoleOutput.contains("RuntimeException"));

        // Check log file
        assertLogFileContains("DEBUG", "TestSource", "Debug with exception");
        assertLogFileContains("RuntimeException", "Test exception");
    }

    @Test
    public void testInfoLogging() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.info("TestSource", "Test info message");

        // Wait for async logging
        Await.until("the async logger to write INFO",
                    () -> errContent.toString().contains("INFO"));

        // Check console output
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("INFO"));
        assertTrue(consoleOutput.contains("TestSource"));
        assertTrue(consoleOutput.contains("Test info message"));

        // Check log file
        assertLogFileContains("INFO", "TestSource", "Test info message");
    }

    @Test
    public void testWarnLogging() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.warn("TestSource", "Test warning message");

        // Wait for async logging
        Await.until("the async logger to write WARN",
                    () -> errContent.toString().contains("WARN"));

        // Check console output
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("WARN"));
        assertTrue(consoleOutput.contains("TestSource"));
        assertTrue(consoleOutput.contains("Test warning message"));

        // Check log file
        assertLogFileContains("WARN", "TestSource", "Test warning message");
    }

    @Test
    public void testWarnLoggingWithThrowable() throws Exception {
        DebugLogger logger        = DebugLogger.getInstance();
        Exception   testException = new IllegalArgumentException("Test warning exception");

        logger.warn("TestSource", "Warning with exception", testException);

        // Wait for async logging
        Await.until("the async logger to write WARN",
                    () -> errContent.toString().contains("WARN"));

        // Check console output
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("WARN"));
        assertTrue(consoleOutput.contains("TestSource"));
        assertTrue(consoleOutput.contains("Warning with exception"));
        assertTrue(consoleOutput.contains("IllegalArgumentException"));

        // Check log file
        assertLogFileContains("WARN", "TestSource", "Warning with exception");
        assertLogFileContains("IllegalArgumentException", "Test warning exception");
    }

    @Test
    public void testErrorLogging() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.error("TestSource", "Test error message");

        // Wait for async logging
        Await.until("the async logger to write ERROR",
                    () -> errContent.toString().contains("ERROR"));

        // Check console output
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("ERROR"));
        assertTrue(consoleOutput.contains("TestSource"));
        assertTrue(consoleOutput.contains("Test error message"));

        // Check log file
        assertLogFileContains("ERROR", "TestSource", "Test error message");
    }

    @Test
    public void testErrorLoggingWithThrowable() throws Exception {
        DebugLogger logger        = DebugLogger.getInstance();
        Exception   testException = new IOException("Test error exception");

        logger.error("TestSource", "Error with exception", testException);

        // Wait for async logging
        Await.until("the async logger to write ERROR",
                    () -> errContent.toString().contains("ERROR"));

        // Check console output
        String consoleOutput = errContent.toString();
        assertTrue(consoleOutput.contains("ERROR"));
        assertTrue(consoleOutput.contains("TestSource"));
        assertTrue(consoleOutput.contains("Error with exception"));
        assertTrue(consoleOutput.contains("IOException"));

        // Check log file
        assertLogFileContains("ERROR", "TestSource", "Error with exception");
        assertLogFileContains("IOException", "Test error exception");
    }

    @Test
    public void testLogCommandWithArgs() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        String[] args = {"arg1", "arg2", "arg3"};
        logger.logCommand("testCommand", args);

        // Check log file
        assertLogFileContains("COMMAND: testCommand", "ARGS: ['arg1', 'arg2', 'arg3']");
    }

    @Test
    public void testLogCommandWithoutArgs() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logCommand("testCommand", null);

        // Check log file
        assertLogFileContains("COMMAND: testCommand");
    }

    @Test
    public void testLogResponseSuccess() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logResponse("testCommand", 0, 1234);

        // Check log file
        assertLogFileContains("RESPONSE: testCommand - SUCCESS", "exit: 0", "duration: 1234ms");
    }

    @Test
    public void testLogResponseFailure() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logResponse("testCommand", 1, 5678);

        // Check log file
        assertLogFileContains("RESPONSE: testCommand - FAILED", "exit: 1", "duration: 5678ms");
    }

    @Test
    public void testLogAIRequest() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logAIRequest("Test prompt for AI", "gpt-4", 0.7);

        // Check log file
        assertLogFileContains("REQUEST to gpt-4", "temp: 0.70", "Test prompt for AI");
    }

    @Test
    public void testLogAIRequestTruncation() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        String longPrompt = "A".repeat(600);
        logger.logAIRequest(longPrompt, "gpt-4", 0.7);

        // Check log file
        assertLogFileContains("REQUEST to gpt-4", "... (truncated)");
    }

    @Test
    public void testLogAIResponse() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logAIResponse("AI response text", 2500);

        // Check log file
        assertLogFileContains("RESPONSE", "duration: 2500ms", "AI response text");
    }

    @Test
    public void testLogFileOperationSuccess() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logFileOperationSucceeded("READ", "/path/to/file.txt");

        // Check log file
        assertLogFileContains("READ: /path/to/file.txt - SUCCESS");
    }

    @Test
    public void testLogFileOperationFailure() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logFileOperationFailed("WRITE", "/path/to/file.txt");

        // Check log file
        assertLogFileContains("WRITE: /path/to/file.txt - FAILED");
    }

    @Test
    public void testLogSecurityEventAllowed() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logSecurityEvent("FILE_ACCESS", "User accessed sensitive file", SecurityOutcome.ALLOWED);

        // Check log file
        assertLogFileContains("FILE_ACCESS - ALLOWED", "User accessed sensitive file");
    }

    @Test
    public void testLogSecurityEventBlocked() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logSecurityEvent("FILE_ACCESS", "User denied access to restricted file", SecurityOutcome.BLOCKED);

        // Check log file
        assertLogFileContains("FILE_ACCESS - BLOCKED", "User denied access to restricted file");
    }

    @Test
    public void testLogPerformance() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        logger.logPerformance("Database query", 1500, "SELECT * FROM users");

        // Check log file
        assertLogFileContains("Database query took 1500ms", "SELECT * FROM users");
    }

    @Test
    public void testTruncateMethod() {
        assertEquals("null", ExchangeTraceLines.truncate(null, 10));
        assertEquals("short", ExchangeTraceLines.truncate("short", 10));

        String result = ExchangeTraceLines.truncate("This is a very long string", 10);
        assertEquals("This is a ... (truncated)", result);
    }

    @Test
    public void testSetDebugEnabled() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        // Disable debug
        logger.setDebugEnabled(false);
        assertFalse(logger.isDebugEnabled());

        // Log something - should not be logged
        logger.debug("TestSource", "This should not be logged");

        // Re-enable debug
        logger.setDebugEnabled(true);
        assertTrue(logger.isDebugEnabled());

        // Log something - should be logged
        logger.debug("TestSource", "This should be logged");

        // One writer drains the queue in order, so once the second message is in the file the
        // first would be too, had it been queued.
        assertLogFileContains("This should be logged");
        assertFalse(debugFileContent().contains("This should not be logged"));
    }

    @Test
    public void testLogFileRotation() throws Exception {
        // The smallest cap the setting can express, so a little over a megabyte rotates the log.
        when(mockLoggingConfig.getMaxLogSize()).thenReturn(1);
        DebugLogger logger = DebugLogger.getInstance();

        String largeMessage = "X".repeat(1000);
        for (int i = 0; i < 1100; i++) {
            logger.info("TestSource", largeMessage);
        }

        Await.until("the debug log to rotate into a second file", () -> debugFiles().size() >= 2);
        assertTrue("Should have rotated debug files", debugFiles().size() >= 2);
    }

    @Test
    public void testConcurrentLogging() throws Exception {
        final DebugLogger logger            = DebugLogger.getInstance();
        final int         threadCount       = 10;
        final int         messagesPerThread = 10;

        Thread[] threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            threads[i] = new Thread(() -> {
                for (int j = 0; j < messagesPerThread; j++) {
                    logger.info("Thread-" + threadId, "Message " + j);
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

        int expected = threadCount * messagesPerThread;
        Await.until("every message to reach the debug log file",
                    () -> linesFromTheThreads(debugFileContent()) == expected);
        String content = debugFileContent();
        for (int i = 0; i < threadCount; i++) {
            for (int j = 0; j < messagesPerThread; j++) {
                String source  = "[Thread-" + i + "]";
                String message = "Message " + j;
                assertTrue(source + " " + message,
                           content.lines().anyMatch(line -> line.contains(source) && line.endsWith(message)));
            }
        }
    }

    private static long linesFromTheThreads(String content) {
        return content.lines().filter(line -> line.matches(".*\\[Thread-\\d+\\] .*Message \\d+")).count();
    }

    @Test
    public void testNoConfigurationAvailable() throws Exception {
        // Reset instance
        Field instanceField = DebugLogger.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, null);

        AdoptedConfiguration.replaceWith(null);

        DebugLogger logger = DebugLogger.getInstance();
        assertFalse(logger.isDebugEnabled());

        // With nowhere configured to write, a line is dropped rather than failing the caller.
        logger.debug("TestSource", "This should not cause an error");
        assertFalse(errContent.toString().contains("This should not cause an error"));
        assertFalse("no debug log is started without a configuration", Files.exists(debugDir()));
    }

    @Test
    public void testConsoleLoggingDisabled() throws Exception {
        when(mockLoggingConfig.isConsoleLoggingEnabled()).thenReturn(false);

        DebugLogger logger = DebugLogger.getInstance();
        logger.debug("TestSource", "Should not appear in console");

        // The console copy is printed by the caller and the file copy later by the writer, so once
        // the file has the line, any console copy would already be there.
        assertLogFileContains("Should not appear in console");

        String consoleOutput = errContent.toString();
        assertFalse(consoleOutput.contains("Should not appear in console"));
    }

    @Test
    public void testLogQueueInterruption() throws Exception {
        DebugLogger logger = DebugLogger.getInstance();

        // Get the debug thread using reflection
        Field writerField = DebugLogger.class.getDeclaredField("writer");
        writerField.setAccessible(true);
        Field threadField = DebugLogWriter.class.getDeclaredField("thread");
        threadField.setAccessible(true);
        Thread debugThread = (Thread) threadField.get(writerField.get(logger));

        // Interrupt the thread
        debugThread.interrupt();

        debugThread.join(5_000);
        assertFalse("an interrupted writer stops", debugThread.isAlive());
    }
}