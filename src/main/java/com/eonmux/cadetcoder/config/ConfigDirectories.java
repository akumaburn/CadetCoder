package com.eonmux.cadetcoder.config;

import com.eonmux.cadetcoder.util.OwnerOnlyFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Makes the directories a configuration names: the base directory, the log file's directory, and
 * the sessions, indexes and models directories under the base.
 *
 * <p>It only creates what is missing, so running it again after a setting changed is free.</p>
 *
 * <p>Stateless, and safe to use from any thread.</p>
 */
final class ConfigDirectories {

    private ConfigDirectories() {
    }

    /**
     * Creates every directory the configuration names that does not exist yet.
     *
     * <p>A failure stops the rest and is reported, rather than thrown: the tool still runs without
     * them, and the user is told when telling them is allowed.</p>
     *
     * @param config  the settings that name the directories
     * @param notices how to tell the user what was done
     */
    static void ensure(Configuration config, Notices notices) {
        try {
            Path baseDir = Paths.get(config.getBaseDir());
            boolean created = createIfMissing(baseDir, "Created base directory: ", notices);
            if (created || isDefault(config, baseDir)) {
                restrictToOwner(baseDir, notices);
            }
            Path logDir = logFileOf(config, baseDir).getParent();
            if (logDir != null) {
                createIfMissing(logDir, "Created log directory: ", notices);
            }
            createIfMissing(baseDir.resolve("sessions"), "Created sessions directory: ", notices);
            createIfMissing(baseDir.resolve("indexes"), "Created indexes directory: ", notices);
            createIfMissing(baseDir.resolve("models"), "Created models directory: ", notices);
        } catch (IOException e) {
            notices.error("Failed to create directories: " + e.getMessage());
        }
    }

    /**
     * Where the log file is.
     *
     * <p>A path under {@code .cadet/} is relative to the home directory, any other relative path to
     * the base directory.</p>
     */
    private static Path logFileOf(Configuration config, Path baseDir) {
        String logFile = config.getLogging().getLogFile();
        if (logFile.startsWith(".cadet/")) {
            return Paths.get(System.getProperty("user.home"), logFile);
        }
        Path given = Paths.get(logFile);
        return given.isAbsolute() ? given : baseDir.resolve(logFile);
    }

    /**
     * Creates a directory that is not there, and says so.
     *
     * @return whether this call created it
     */
    private static boolean createIfMissing(Path directory, String announcement, Notices notices)
            throws IOException {
        if (Files.exists(directory)) {
            return false;
        }
        Files.createDirectories(directory);
        notices.success(announcement + directory);
        return true;
    }

    /**
     * Whether this is the default base directory, which this tool owns.
     *
     * <p>A directory the user named is made owner-only only when this run created it, because it
     * may be shared with other things.</p>
     */
    private static boolean isDefault(Configuration config, Path baseDir) {
        Path defaultDir = Paths.get(config.defaultBaseDir()).toAbsolutePath().normalize();
        return baseDir.toAbsolutePath().normalize().equals(defaultDir);
    }

    /**
     * Makes the base directory owner-only.
     *
     * <p>It holds sessions, logs and an index of the user's code, which carry file contents and
     * command output. The default directory is repaired on every start, the same way the
     * configuration file is, so an install made before this rule is covered too.</p>
     */
    private static void restrictToOwner(Path baseDir, Notices notices) {
        String problem = OwnerOnlyFile.restrictDirectory(baseDir);
        if (problem != null) {
            notices.warning("Could not make " + baseDir + " private to you: " + problem);
        }
    }
}
