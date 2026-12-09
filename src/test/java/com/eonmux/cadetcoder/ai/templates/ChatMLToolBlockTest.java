package com.eonmux.cadetcoder.ai.templates;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ChatMLToolBlockTest {

    private static final ChatTemplate.Tool READ =
        new ChatTemplate.Tool("read", "Read a file", Map.of("type", "object"));

    @Test
    void theSystemPromptLeadsTheToolsAndTheTurnIsClosed() {
        String block = ChatMLToolBlock.render("Be brief.", List.of(READ));

        assertThat(block).startsWith("<|im_start|>system\nBe brief.\n\n");
        assertThat(block).contains(READ.toJson() + "\n");
        assertThat(block.strip()).endsWith("<|im_end|>");
    }

    @Test
    void anEmptySystemPromptIsLeftOut() {
        assertThat(ChatMLToolBlock.render("", List.of(READ)))
            .startsWith("<|im_start|>system\n")
            .doesNotStartWith("<|im_start|>system\n\n");
        assertThat(ChatMLToolBlock.render(null, List.of(READ)))
            .isEqualTo(ChatMLToolBlock.render("", List.of(READ)));
    }

    @Test
    void eachToolIsOfferedOnItsOwnLine() {
        ChatTemplate.Tool write = new ChatTemplate.Tool("write", "Write a file", Map.of());

        String block = ChatMLToolBlock.render("", List.of(READ, write));

        assertThat(block).contains(READ.toJson() + "\n" + write.toJson() + "\n");
    }
}
