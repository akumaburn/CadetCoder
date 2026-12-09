package com.eonmux.cadetcoder.security;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Whether the redirections of a line leave the scripts it runs as they are shown.
 *
 * <p>A script is shown as what will run, so a line that writes into one of its own scripts, under
 * any name, names no script at all.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
final class ScriptWrites {

    private ScriptWrites() {
    }

    /**
     * @param redirects the line's redirections
     * @param scripts   the scripts the line runs
     * @param here      the directory the line runs in
     * @return whether every redirection writes, to a file it names plainly, and none into a script
     */
    static boolean spareTheScripts(List<ShellCommandLine.Redirect> redirects, List<Path> scripts,
                                   Path here) {
        for (ShellCommandLine.Redirect redirect : redirects) {
            if (!redirect.writes() || redirect.target().contains("$")) {
                return false;
            }
            for (Path script : scripts) {
                if (writesInto(redirect.target(), here, script)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether a redirection writes into the script, through any link on the way. */
    private static boolean writesInto(String target, Path here, Path script) {
        Path path = PlainPath.resolve(target, here);
        if (path == null || path.equals(script)) {
            return true;
        }
        try {
            // The same file under another name, through a link or a hard link, or in another case
            // on a file system that ignores case, is still the script.
            return Files.exists(path) && Files.isSameFile(path, script);
        } catch (IOException | SecurityException unresolved) {
            return true;
        }
    }
}
