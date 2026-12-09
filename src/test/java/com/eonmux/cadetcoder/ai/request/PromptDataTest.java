package com.eonmux.cadetcoder.ai.request;

import com.eonmux.cadetcoder.ai.templates.LegacyTemplate;

import com.eonmux.cadetcoder.ai.templates.ChatTemplate;
import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class PromptDataTest {

    private final ChatTemplateRegistry templates = new ChatTemplateRegistry();

    @Test
    void testConstructor_BasicTwoArgs() {
        PromptData promptData = new PromptData("System prompt", "User prompt");

        assertThat(promptData.getSystemPrompt()).isEqualTo("System prompt");
        assertThat(promptData.getUserPrompt()).isEqualTo("User prompt");
        assertThat(promptData.getTemplate()).isNull();
        assertThat(promptData.getChatTemplateName()).isNull();
    }

    @Test
    void testConstructor_WithChatTemplateName() {
        PromptData promptData = new PromptData("System", "User", "chatml");

        assertThat(promptData.getSystemPrompt()).isEqualTo("System");
        assertThat(promptData.getUserPrompt()).isEqualTo("User");
        assertThat(promptData.getChatTemplateName()).isEqualTo("chatml");
        assertThat(promptData.getTemplate()).isNull();
    }

    @Test
    void testConstructor_WithLegacyTemplate() {
        LegacyTemplate template   = LegacyTemplate.CHATML;
        PromptData             promptData = new PromptData("System", "User", template);

        assertThat(promptData.getSystemPrompt()).isEqualTo("System");
        assertThat(promptData.getUserPrompt()).isEqualTo("User");
        assertThat(promptData.getTemplate()).isEqualTo(template);
        assertThat(promptData.getChatTemplateName()).isNull();
    }

    @Test
    void testConstructor_FullConstructor() {
        LegacyTemplate template   = LegacyTemplate.CHATML;
        PromptData             promptData = new PromptData("System", "User", template, "chatml");

        assertThat(promptData.getSystemPrompt()).isEqualTo("System");
        assertThat(promptData.getUserPrompt()).isEqualTo("User");
        assertThat(promptData.getTemplate()).isEqualTo(template);
        assertThat(promptData.getChatTemplateName()).isEqualTo("chatml");
    }

    @Test
    void testFormatted_DefaultConcatenation() {
        PromptData promptData = new PromptData("System prompt", "User prompt");

        assertThat(promptData.formattedWith(templates, null)).isEqualTo("System prompt\n\nUser prompt");
    }

    @Test
    void testFormatted_WithChatTemplate() {
        PromptData promptData = new PromptData("System", "User", "chatml");

        assertThat(promptData.formattedWith(templates, null)).isEqualTo(chatml("System", "User"));
    }

    @Test
    void testFormatted_TheNamedTemplateOutranksTheConfiguredOne() {
        PromptData promptData = new PromptData("System", "User", "chatml");

        assertThat(promptData.formattedWith(templates, "plain")).isEqualTo(chatml("System", "User"));
    }

    @Test
    void testToString_NamesTheSizesNotTheText() {
        PromptData promptData = new PromptData("System", "User");

        assertThat(promptData.toString()).doesNotContain("System").doesNotContain("User")
                                         .contains("system=6 chars").contains("user=4 chars");
    }

    @Test
    void testEquals() {
        PromptData pd1 = new PromptData("System", "User");
        PromptData pd2 = new PromptData("System", "User");
        PromptData pd3 = new PromptData("Different", "User");
        PromptData pd4 = new PromptData("System", "User", "template");

        assertThat(pd1).isEqualTo(pd2);
        assertThat(pd1).isNotEqualTo(pd3);
        assertThat(pd1).isNotEqualTo(pd4);
        assertThat(pd1).isNotEqualTo(null);
        assertThat(pd1).isNotEqualTo("not a PromptData");
    }

    @Test
    void testHashCode() {
        PromptData pd1 = new PromptData("System", "User");
        PromptData pd2 = new PromptData("System", "User");

        assertThat(pd1.hashCode()).isEqualTo(pd2.hashCode());
    }

    @Test
    void testNullHandling() {


        // Constructor should handle nulls
        PromptData promptData = new PromptData(null, null);

        assertThat(promptData.getSystemPrompt()).isNull();
        assertThat(promptData.getUserPrompt()).isNull();

        // Formatting should handle nulls gracefully
        assertThat(promptData.formattedWith(templates, null)).isEqualTo("null\n\nnull");
    }

    @Test
    void testFormatted_WithConfiguredTemplate() {
        PromptData promptData = new PromptData("System", "User");

        assertThat(promptData.formattedWith(templates, "chatml")).isEqualTo(chatml("System", "User"));
    }

    private String chatml(String system, String user) {
        return templates.getTemplate("chatml")
                        .formatConversation(system, List.of(new ChatTemplate.Message("user", user)));
    }
}