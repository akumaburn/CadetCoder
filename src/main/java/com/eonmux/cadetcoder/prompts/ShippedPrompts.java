package com.eonmux.cadetcoder.prompts;

import com.eonmux.cadetcoder.logging.CadetLogger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The prompt templates packaged with the tool, read from the class path.
 *
 * <p>Stateless and thread-safe.</p>
 */
final class ShippedPrompts {

    /** Logged under the engine's name, since the engine is what a reader of the log asked. */
    private static final CadetLogger LOGGER    = CadetLogger.getLogger(PromptTemplateEngine.class);
    private static final String      DIRECTORY = "/prompts/default/";

    /**
     * The prompt templates that ship with the tool.
     *
     * <p>One list, used both to seed the {@code .example} files and to answer {@code prompt list},
     * so a template added to one cannot be missing from the other.</p>
     */
    static final List<String> NAMES = List.of(
            "system", "chat", "edit", "analyze", "explain",
            "suggest", "refactor", "agent", "webfetch", "websearch", "ubermode");

    private ShippedPrompts() {
    }

    /**
     * A shipped prompt document.
     *
     * @param filename the document's file name, such as {@code chat.json}
     * @return its text, or {@code null} when none ships by that name or it cannot be read
     */
    static String document(String filename) {
        try (InputStream is = ShippedPrompts.class.getResourceAsStream(DIRECTORY + filename)) {
            if (is != null) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            LOGGER.error("Failed to load default prompt: " + filename, e);
        }
        return null;
    }

    /**
     * Content a shipped prompt document names by its {@code content_path}.
     *
     * @param contentPath the path, relative to the shipped prompt directory
     * @return the content, or a sentence saying it could not be loaded
     */
    static String content(String contentPath) {
        String resourcePath = DIRECTORY + contentPath;
        try (InputStream is = ShippedPrompts.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                LOGGER.error("Failed to find prompt content file at: " + resourcePath);
                return "Failed to load prompt content from: " + contentPath;
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("Failed to load prompt content from path: " + contentPath, e);
            return "Error loading prompt content: " + e.getMessage();
        }
    }
}
