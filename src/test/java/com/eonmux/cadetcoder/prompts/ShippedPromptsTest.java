package com.eonmux.cadetcoder.prompts;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The prompt documents and their content that ship inside the jar.
 *
 * <p>Locks that every name the tool lists has a document, that a missing one is an absence rather
 * than a failure, and that missing content is said in words a prompt can carry.</p>
 */
class ShippedPromptsTest {

    @Test
    void everyListedPromptShipsADocument() {
        for (String name : ShippedPrompts.NAMES) {
            String document = ShippedPrompts.document(name + ".json");

            assertThat(document).as(name).isNotBlank();
        }
    }

    @Test
    void aDocumentThatDoesNotShipIsAbsent() {
        String document = ShippedPrompts.document("no-such-prompt.json");

        assertThat(document).isNull();
    }

    @Test
    void contentNamedByADocumentIsRead() {
        String content = ShippedPrompts.content("content/chat.md");

        assertThat(content).isNotBlank().doesNotStartWith("Failed to load");
    }

    @Test
    void missingContentIsSaidInWords() {
        String content = ShippedPrompts.content("content/no-such-file.md");

        assertThat(content).isEqualTo("Failed to load prompt content from: content/no-such-file.md");
    }
}
