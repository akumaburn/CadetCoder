package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.Main;
import com.eonmux.cadetcoder.testing.TestSurroundings;
import com.eonmux.cadetcoder.ui.OutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run started the way the program starts writes the logs its configuration file asks for.
 *
 * <p>The session logger and the debug logger are process-wide and settle what they write when they
 * are first used: before the configuration is handed to them they write nothing, and before the
 * session is handed to them the session log is named by the time it started. So the order of
 * start-up is what decides whether {@code logging.debugEnabled} in {@code config.json} produces a
 * debug log at all, and whether the session log can be found by the session's id. This runs the
 * real start-up and looks at what it left behind.</p>
 */
public class AstartedRunWritesTheLogsItsConfigurationAsksForTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Path baseDir;
    private Path configFile;

    @Before
    public void setUp() throws Exception {
        retireTheLoggers();
        baseDir    = folder.newFolder("base").toPath();
        configFile = baseDir.resolve("config.json");
        Files.writeString(configFile, "{\"baseDir\":\"" + baseDir + "\","
                                      + "\"logging\":{\"debugEnabled\":true}}");
    }

    @After
    public void tearDown() throws Exception {
        retireTheLoggers();
    }

    /**
     * Shuts down the process's loggers, whichever test started them, and forgets them, so the run
     * under test starts its own and none is left holding its files open.
     */
    private static void retireTheLoggers() throws ReflectiveOperationException {
        SessionLogger session = instanceOf(SessionLogger.class);
        if (session != null) {
            session.shutdown();
        }
        DebugLogger debug = instanceOf(DebugLogger.class);
        if (debug != null) {
            debug.shutdown();
        }
        forget(SessionLogger.class);
        forget(DebugLogger.class);
    }

    @Test
    public void bothTheDebugLogAndASessionLogNamedForTheSessionAreWritten() throws Exception {
        List<String> shown = OutputCapture.collect(() -> Main.execute(
                new String[] {"--config", configFile.toString(), "session", "status"},
                TestSurroundings.offline()));

        assertThat(filesIn(baseDir.resolve("logs").resolve("debug")))
                .as("logging.debugEnabled in the configuration file started the debug log")
                .isNotEmpty();
        String sessionId = shown.stream()
                                .map(String::strip)
                                .filter(line -> line.startsWith("Id "))
                                .map(line -> line.substring("Id ".length()).strip())
                                .findFirst()
                                .orElseThrow(() -> new AssertionError("no session id in " + shown));
        assertThat(filesIn(baseDir.resolve("sessions").resolve("logs")))
                .as("the session log is named after the run's session")
                .anySatisfy(name -> assertThat(name).startsWith(sessionId + "_"));
    }

    private static List<String> filesIn(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString()).toList();
        }
    }

    @SuppressWarnings ("unchecked")
    private static <T> T instanceOf(Class<T> logger) throws ReflectiveOperationException {
        Field instance = logger.getDeclaredField("instance");
        instance.setAccessible(true);
        return (T) instance.get(null);
    }

    private static void forget(Class<?> logger) throws ReflectiveOperationException {
        Field instance = logger.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, null);
    }
}
