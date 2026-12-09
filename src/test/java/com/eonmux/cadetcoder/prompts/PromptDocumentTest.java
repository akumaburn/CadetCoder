package com.eonmux.cadetcoder.prompts;

import org.junit.jupiter.api.Test;

import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reading the template out of a prompt document, in each of the shapes one can take.
 *
 * <p>Locks the order the fields are asked in ({@code content_path}, then {@code content}, then
 * {@code template}), and that a document that is not a prompt document is used as the template
 * itself rather than lost.</p>
 */
class PromptDocumentTest {

    private static final UnaryOperator<String> NAMED = path -> "text of " + path;

    @Test
    void aContentPathIsTurnedIntoTheTextItNames() {
        String json = "{\"content_path\": \"content/chat.md\", \"content\": \"inline\"}";

        String template = PromptDocument.templateIn(json, NAMED);

        assertThat(template).isEqualTo("text of content/chat.md");
    }

    @Test
    void inlineContentIsUsedWhenNoPathIsNamed() {
        String json = "{\"content\": \"inline\", \"template\": \"older\"}";

        String template = PromptDocument.templateIn(json, NAMED);

        assertThat(template).isEqualTo("inline");
    }

    @Test
    void theOldestFieldIsStillRead() {
        String json = "{\"template\": \"older\"}";

        String template = PromptDocument.templateIn(json, NAMED);

        assertThat(template).isEqualTo("older");
    }

    @Test
    void aDocumentNamingNoTemplateIsItsOwnTemplate() {
        String json = "{\"name\": \"chat\"}";

        String template = PromptDocument.templateIn(json, NAMED);

        assertThat(template).isEqualTo(json);
    }

    @Test
    void textThatIsNotJsonIsItsOwnTemplate() {
        String text = "You are a helpful assistant.";

        String template = PromptDocument.templateIn(text, NAMED);

        assertThat(template).isEqualTo(text);
    }

    @Test
    void aJsonNullIsItsOwnTemplate() {
        String template = PromptDocument.templateIn("null", NAMED);

        assertThat(template).isEqualTo("null");
    }
}
