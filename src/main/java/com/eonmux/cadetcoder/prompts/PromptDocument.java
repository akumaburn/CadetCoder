package com.eonmux.cadetcoder.prompts;

import com.eonmux.cadetcoder.logging.CadetLogger;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.InvalidPathException;
import java.util.function.UnaryOperator;

/**
 * Reads the template out of a prompt document.
 *
 * <p>Stateless and thread-safe: the mapper is only read through, which Jackson allows from any
 * number of threads.</p>
 */
final class PromptDocument {

    /** Logged under the engine's name, since the engine is what a reader of the log asked. */
    private static final CadetLogger  LOGGER = CadetLogger.getLogger(PromptTemplateEngine.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PromptDocument() {
    }

    /**
     * The template a prompt document carries.
     *
     * @param jsonContent the document
     * @param contentAt   how a {@code content_path} is turned into the text it names
     * @return the template, or the document itself when it is not a prompt document
     */
    static String templateIn(String jsonContent, UnaryOperator<String> contentAt) {
        try {
            ObjectNode promptNode = MAPPER.readValue(jsonContent, ObjectNode.class);
            if (promptNode == null) {
                LOGGER.error("Failed to parse prompt JSON");
                return jsonContent;
            }
            return templateOf(promptNode, contentAt, jsonContent);
        } catch (JsonProcessingException | InvalidPathException e) {
            LOGGER.error("Failed to parse prompt JSON", e);
            return jsonContent;
        }
    }

    /** The template in a parsed document, or the document's text when it names none. */
    private static String templateOf(ObjectNode promptNode, UnaryOperator<String> contentAt,
                                     String jsonContent) {
        // content_path is the current format; content and template are the older ones.
        if (promptNode.has("content_path")) {
            return contentAt.apply(promptNode.get("content_path").asText());
        }
        if (promptNode.has("content")) {
            return promptNode.get("content").asText();
        }
        if (promptNode.has("template")) {
            return promptNode.get("template").asText();
        }
        LOGGER.warn("Prompt JSON missing 'content', 'content_path', or 'template' field");
        return jsonContent;
    }
}
