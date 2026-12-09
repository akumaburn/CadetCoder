package com.eonmux.cadetcoder.config;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

/**
 * The directory this tool keeps its files in when the configuration names no other:
 * {@code ~/.cadet}.
 *
 * <p>It is the default of the {@code baseDir} setting, and it holds {@code config.json} unless
 * {@code --config} names another file. The configuration cannot say where it is itself, so this is
 * the one location resolved before anything is read: once, by whoever starts the program.</p>
 *
 * <p>Immutable and thread-safe.</p>
 *
 * @param directory the directory, absolute
 */
public record CadetHome(Path directory) {

    /** The name of the configuration file inside the directory. */
    private static final String CONFIG_FILE = "config.json";

    /**
     * Refuses a missing directory, which every later path would otherwise be resolved against.
     *
     * @param directory the directory
     */
    public CadetHome {
        Objects.requireNonNull(directory, "directory");
    }

    /**
     * The directory under the home directory of the account running the program.
     *
     * @return {@code ~/.cadet}
     */
    public static CadetHome ofUser() {
        return new CadetHome(Paths.get(System.getProperty("user.home"), ".cadet"));
    }

    /**
     * The configuration file in this directory.
     *
     * @return {@code config.json} inside the directory
     */
    public Path configFile() {
        return directory.resolve(CONFIG_FILE);
    }

    /**
     * Whether a path names this directory.
     *
     * @param path a path, relative or absolute
     * @return whether it names this directory once both are absolute and normalized
     */
    public boolean isThis(Path path) {
        return path.toAbsolutePath().normalize().equals(directory.toAbsolutePath().normalize());
    }

    /** @return the directory, as the {@code baseDir} setting holds it */
    @Override
    public String toString() {
        return directory.toString();
    }
}
