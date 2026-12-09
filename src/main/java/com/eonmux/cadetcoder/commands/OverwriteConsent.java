package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * Whether {@code write} may replace a file that already exists.
 *
 * <p>It may when the caller gave {@code -f}, or when the configuration does not ask for
 * confirmation; otherwise the person is asked, with what the file holds and what would replace
 * it.</p>
 *
 * <p>Stateless.</p>
 */
final class OverwriteConsent {

    private OverwriteConsent() {
    }

    /**
     * Decides, asking the person when that is required, whether the existing file may be
     * replaced. A refusal is reported to the user.
     *
     * @param path     the existing file
     * @param request  the write that would replace it
     * @param security the security settings, which say whether to ask at all
     * @return {@code true} if the write may go ahead
     */
    static boolean isGiven(Path path, WriteRequest request, SecurityConfig security) {
        if (request.force() || !security.isRequireConfirmation()) {
            return true;
        }
        OutputFormatter.printWarning("File already exists: " + path);
        if (OutputRouter.getInstance().getConfirmation(question(path, request.content()))) {
            return true;
        }
        OutputFormatter.printInfo("Write cancelled; nothing was changed. Give -f to "
                                  + "overwrite an existing file without being asked.");
        return false;
    }

    /**
     * The question asked before an existing file is replaced, with what it replaces.
     *
     * <p>In auto mode a model answers it and sees nothing but this text, so "Overwrite?" asked it
     * about nothing in particular.</p>
     *
     * @param path    the file
     * @param content what is to be written, or {@code null} when it is typed in afterwards
     * @return the question
     */
    static String question(Path path, String content) {
        String now;
        try (Stream<String> lines = Files.lines(path)) {
            now = lines.count() + " lines";
        } catch (IOException | UncheckedIOException unreadable) {
            now = "contents that could not be counted";
        }
        String next = content == null ? "content to be typed in"
                                      : content.lines().count() + " lines";
        return "Overwrite " + path + ", which holds " + now + ", with " + next + "?";
    }
}
