package com.eonmux.cadetcoder.ai.templates;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How a system half and the turns after it are laid out in the legacy templates.
 */
public class TemplatedConversationTest {

    @Test
    public void chatMlFramesTheSystemHalfAndEachTurn() {
        TemplatedConversation conversation = new TemplatedConversation(LegacyTemplate.CHATML);
        conversation.setContext("be brief");
        conversation.addUserTurn("hi");
        conversation.addAssistantTurn("hello");

        String built = conversation.build();

        assertThat(built).isEqualTo("<|im_start|>system\nbe brief<|im_end|>\n"
                                    + "<|im_start|>user\nhi<|im_end|>"
                                    + "<|im_start|>assistant\nhello<|im_end|>");
    }

    @Test
    public void turnsAlternateAndTheLongerSideRunsOn() {
        TemplatedConversation conversation = new TemplatedConversation(LegacyTemplate.DEEPSEEK);
        conversation.setContext("ctx");
        conversation.addUserTurn("one");
        conversation.addUserTurn("two");
        conversation.addAssistantTurn("first");

        String built = conversation.build();

        assertThat(built).isEqualTo("ctx\n<|User|>one<|Assistant|>first<|end_of_sentence|><|User|>two");
    }

    @Test
    public void anInputIsFramedAsTheTurnTheModelAnswersNext() {
        TemplatedConversation chatMl   = new TemplatedConversation(LegacyTemplate.CHATML);
        TemplatedConversation openChat = new TemplatedConversation(LegacyTemplate.OPENCHAT);
        TemplatedConversation alpaca   = new TemplatedConversation(LegacyTemplate.ALPACA);

        assertThat(chatMl.prepareInput("q")).isEqualTo("<|im_start|>user q <|im_end|><|im_start|>assistant\n");
        assertThat(openChat.prepareInput("q")).isEqualTo("q<|end_of_turn|>\n");
        assertThat(alpaca.prepareInput("q")).isEqualTo("q");
    }

    @Test
    public void aMissingSystemHalfIsWrittenAsAppendingItWouldBe() {
        TemplatedConversation conversation = new TemplatedConversation(LegacyTemplate.INTEL_NEURALCHAT);

        assertThat(conversation.build()).isEqualTo("### System:\nnull\n");
    }

    @Test
    public void conversationsWithTheSameStateAreEqual() {
        TemplatedConversation first  = new TemplatedConversation(LegacyTemplate.V7_TEKKEN);
        TemplatedConversation second = new TemplatedConversation(LegacyTemplate.V7_TEKKEN);
        first.addUserTurn("x");
        second.addUserTurn("x");

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
        second.setTemplate(LegacyTemplate.CHATML);
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    public void aConfiguredChatTemplateNamesItsLegacyTemplate() {
        assertThat(LegacyTemplate.forChatTemplate("llama2")).isEqualTo(LegacyTemplate.LLAMA_V2);
        assertThat(LegacyTemplate.forChatTemplate("INTEL-NEURAL")).isEqualTo(LegacyTemplate.INTEL_NEURALCHAT);
        assertThat(LegacyTemplate.forChatTemplate("chatml-advanced")).isEqualTo(LegacyTemplate.CHATML);
        assertThat(LegacyTemplate.forChatTemplate("tekken")).isEqualTo(LegacyTemplate.V7_TEKKEN);
        assertThat(LegacyTemplate.forChatTemplate("no-such-template")).isEqualTo(LegacyTemplate.CHATML);
        assertThat(LegacyTemplate.forChatTemplate(null)).isEqualTo(LegacyTemplate.CHATML);
    }
}
