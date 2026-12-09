package com.eonmux.cadetcoder.ai.templates;

import java.util.List;

/**
 * The ChatML system turn that offers a model its tools.
 *
 * <p>Both ChatML templates offer tools in the same words, the ones the Qwen and Hermes families
 * were trained on. Held once, the two cannot drift apart into teaching a model two different ways
 * to call the same tool.</p>
 */
final class ChatMLToolBlock {

    private static final String TOOLS_PREAMBLE = """
            # Tools

            You may call one or more functions to assist with the user query.

            You are provided with function signatures within <tools></tools> XML tags:
            <tools>
            """;

    private static final String CALL_INSTRUCTIONS = """
            </tools>

            For each function call, return a json object with function name and arguments within \
            <tool_call></tool_call> XML tags:
            <tool_call>
            {"name": <function-name>, "arguments": <args-json-object>}
            </tool_call><|im_end|>
            """;

    private ChatMLToolBlock() {
    }

    /**
     * Renders the system turn, with the caller's system prompt ahead of the tools.
     *
     * @param systemPrompt the instructions the tools are added to; omitted when {@code null} or
     *                     empty
     * @param tools        the tools to offer; never {@code null}
     * @return the whole system turn, ending with its {@code <|im_end|>} line
     */
    static String render(String systemPrompt, List<ChatTemplate.Tool> tools) {
        StringBuilder block = new StringBuilder("<|im_start|>system\n");
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            block.append(systemPrompt).append("\n\n");
        }
        block.append(TOOLS_PREAMBLE);
        for (ChatTemplate.Tool tool : tools) {
            block.append(tool.toJson()).append("\n");
        }
        return block.append(CALL_INSTRUCTIONS).toString();
    }
}
