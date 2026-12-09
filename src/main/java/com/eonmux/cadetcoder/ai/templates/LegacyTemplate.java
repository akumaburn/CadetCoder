package com.eonmux.cadetcoder.ai.templates;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The legacy prompt formats, and how each frames the system half, the turns and an input.
 *
 * <p>Kept beside the chat templates, which supersede them: a request names one of these only when
 * no chat template formats it.</p>
 *
 * <p>Immutable, and so thread-safe.</p>
 */
public enum LegacyTemplate {

    ALPACA(new Frame(Frame.ALPACA_HEADER, "\n"), Frame.PLAIN, Frame.PLAIN, Frame.PLAIN, "alpaca"),
    ALPACA_SYSTEM(new Frame("", "\n"), Frame.PLAIN, Frame.PLAIN, Frame.PLAIN, "alpaca-system"),
    LLAMA_V2(new Frame("<s>[INST] <<SYS>>\n", "\n<</SYS>>\n"), Frame.PLAIN, Frame.PLAIN,
             Frame.PLAIN, "llama2"),
    INTEL_NEURALCHAT(new Frame("### System:\n", "\n"), Frame.PLAIN, Frame.PLAIN, Frame.PLAIN,
                     "intel-neural"),
    CHATML(new Frame("<|im_start|>system\n", "<|im_end|>\n"),
           new Frame("<|im_start|>user\n", "<|im_end|>"),
           new Frame("<|im_start|>assistant\n", "<|im_end|>"),
           new Frame("<|im_start|>user ", " <|im_end|><|im_start|>assistant\n"),
           "chatml", "chatml-advanced"),
    OPENCHAT(new Frame(Frame.ALPACA_HEADER, "\n"), new Frame("", "<|end_of_turn|>"),
             new Frame("", "<|end_of_turn|>"), new Frame("", "<|end_of_turn|>\n"), "openchat"),
    V7_TEKKEN(new Frame("<s>[SYSTEM_PROMPT]\n", "[/SYSTEM_PROMPT]\n"),
              new Frame("[INST]", "[/INST]"), new Frame("", "</s>"), Frame.PLAIN, "tekken"),
    DEEPSEEK(new Frame("", "\n"), new Frame("<|User|>", ""),
             new Frame("<|Assistant|>", "<|end_of_sentence|>"), Frame.PLAIN, "deepseek"),
    /** Rendered through the chat template registry; new code should use chat template names. */
    @Deprecated
    LLAMA3(Frame.PLAIN, Frame.PLAIN, Frame.PLAIN, Frame.PLAIN, "llama3");

    private final Frame        system;
    private final Frame        user;
    private final Frame        assistant;
    private final Frame        input;
    private final List<String> chatTemplateNames;

    LegacyTemplate(Frame system, Frame user, Frame assistant, Frame input, String... chatTemplateNames) {
        this.system            = system;
        this.user              = user;
        this.assistant         = assistant;
        this.input             = input;
        this.chatTemplateNames = List.of(chatTemplateNames);
    }

    /** @return the system half, framed */
    String frameSystem(String context) {
        return system.wrap(context);
    }

    /** @return one user turn, framed */
    String frameUser(String turn) {
        return user.wrap(turn);
    }

    /** @return one assistant turn, framed */
    String frameAssistant(String turn) {
        return assistant.wrap(turn);
    }

    /** @return an input the model answers next, framed */
    String frameInput(String text) {
        return input.wrap(text);
    }

    /**
     * @param chatTemplateName the configured chat template, or {@code null}
     * @return the legacy template of that name; ChatML for any other
     */
    public static LegacyTemplate forChatTemplate(String chatTemplateName) {
        if (chatTemplateName == null) {
            return CHATML;
        }
        String name = chatTemplateName.toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                     .filter(template -> template.chatTemplateNames.contains(name))
                     .findFirst()
                     .orElse(CHATML);
    }

    /**
     * What a template puts on either side of one part of the prompt.
     *
     * @param before what goes in front of it
     * @param after  what follows it
     */
    private record Frame(String before, String after) {

        /** Nothing on either side. */
        static final Frame PLAIN = new Frame("", "");

        /** How the Alpaca and OpenChat formats introduce the system half. */
        static final String ALPACA_HEADER =
                "Below is an instruction that describes a task, paired with an input that provides further context. Write a response that appropriately completes the request. \n ### Instruction:";

        /** @return the text framed; {@code null} is written as {@code "null"}, as appending it does */
        String wrap(String text) {
            return before + text + after;
        }
    }
}
