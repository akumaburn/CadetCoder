package com.eonmux.cadetcoder.security;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * A path on a command line that names its file plainly: no option, no {@code ..} step.
 *
 * <p>Stateless and thread-safe.</p>
 */
final class PlainPath {

    private PlainPath() {
    }

    /**
     * A path with no {@code ..} step, resolved from {@code here}.
     *
     * @param name the path as written
     * @param here the directory a relative path is resolved against
     * @return the absolute, normalized path, or {@code null} when the text is an option or holds a
     *         {@code ..} step
     * @throws java.nio.file.InvalidPathException when the text is not a path
     */
    static Path resolve(String name, Path here) {
        if (name.isEmpty() || name.startsWith("-")) {
            return null;
        }
        Path given = Paths.get(name);
        for (Path step : given) {
            if (step.toString().equals("..")) {
                return null;
            }
        }
        return (given.isAbsolute() ? given : here.resolve(given)).toAbsolutePath().normalize();
    }

    /**
     * The regular file a plain path names.
     *
     * @param name the path as written
     * @param here the directory a relative path is resolved against
     * @return the file, or {@code null} when the path is not plain or names no regular file
     */
    static Path regularFile(String name, Path here) {
        Path path = resolve(name, here);
        return path != null && Files.isRegularFile(path) ? path : null;
    }
}
