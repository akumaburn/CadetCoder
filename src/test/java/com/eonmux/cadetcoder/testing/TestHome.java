package com.eonmux.cadetcoder.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * Points {@code user.home} at the test home directory before any test class is loaded.
 *
 * <p>The program resolves its configuration directory, {@code ~/.cadet}, its shell history and
 * its log from {@code user.home}, and {@link TestServices} creates its configuration directories
 * there. A test run must never read or write the developer's real home directory.</p>
 *
 * <p>The build names the test home in {@value #PROPERTY}. A {@code -Duser.home=...} on the Maven
 * command line overrides the {@code user.home} the build sets for the tests, but it does not
 * override this listener, which runs after the test process starts and before the first test
 * class loads. When {@value #PROPERTY} is not set, as in a test started outside Maven, the tests
 * get a new directory under the system temporary directory.</p>
 *
 * <p>Registered through {@code META-INF/services}, so the launcher applies it to every engine.</p>
 */
public final class TestHome implements LauncherSessionListener {

    /** The system property in which the build names the test home directory. */
    public static final String PROPERTY = "cadet.test.home";

    private static Path home;

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        System.setProperty("user.home", directory().toString());
    }

    /**
     * The test home directory, created at the first call.
     *
     * @return the absolute path of the test home directory
     */
    public static synchronized Path directory() {
        if (home == null) {
            home = create();
        }
        return home;
    }

    private static Path create() {
        String named = System.getProperty(PROPERTY, "");
        try {
            if (named.isBlank()) {
                return Files.createTempDirectory("cadet-test-home-").toAbsolutePath();
            }
            return Files.createDirectories(Paths.get(named).toAbsolutePath());
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }
}
