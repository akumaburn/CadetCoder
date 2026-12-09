package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.prompts.TemplatePromptBuilder;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.HashMap;
import java.util.Map;

/**
 * What the AI makes of a fetched page, and the follow-up questions asked about it.
 *
 * <p>Not thread-safe; used by one step machine at a time.</p>
 */
final class PageAnalysis {

    private static final String SOURCE = "AI Analysis";

    private final LoggingCommandSupport log;

    /** The model the page is put to, and the template the question is written from. */
    private final ModelAccess           model;
    /** What the time the model took to answer is measured on. */
    private final Ticker                ticker;

    /**
     * @param log    where the analysis is recorded, prompt and answer in full, for the debug log
     * @param model  the model the page is put to, and the template the question is written from
     * @param ticker what the time the model took to answer is measured on
     */
    PageAnalysis(LoggingCommandSupport log, ModelAccess model, Ticker ticker) {
        this.log    = log;
        this.model  = model;
        this.ticker = ticker;
    }

    /**
     * The {@code process_content} step: answers the prompt about the page and shows the answer.
     *
     * @param context the step context, holding the page, its URL and the prompt
     * @return the question whether to ask a follow-up, or the failure of the AI call
     */
    StepResult analysed(Map<String, Object> context) {
        String fetchedUrl     = (String) context.get("url");
        String userPrompt     = (String) context.get("prompt");
        String fetchedContent = (String) context.get("content");

        OutputFormatter.printInfo("Processing with AI...");
        String aiResponse;
        try {
            aiResponse = answer(fetchedUrl, userPrompt, fetchedContent);
        } catch (LLMException | IllegalStateException e) {
            return StepResult.failure("Error processing content: " + e.getMessage(), context);
        }
        OutputFormatter.printHeader("AI Analysis:");
        UnifiedOutput.println(aiResponse);

        context.put("analysis", aiResponse);
        context.put("step", "ask_follow_up");
        return StepResult.continuing("", context,
                "Would you like to ask any follow-up questions about this content? (yes/no)");
    }

    /**
     * The {@code ask_follow_up} step.
     *
     * @param context the step context
     * @param reply   the answer to whether there is a follow-up question
     * @return the request for the question, or the end of the analysis
     */
    static StepResult followUpWanted(Map<String, Object> context, String reply) {
        if (reply != null && reply.toLowerCase().contains("yes")) {
            context.put("step", "get_follow_up");
            return StepResult.continuing("", context,
                    "What follow-up question would you like to ask?");
        }
        return StepResult.success("Analysis complete", context);
    }

    /** The AI's answer to the prompt about the page, with the exchange logged. */
    private String answer(String fetchedUrl, String userPrompt, String fetchedContent) {
        String fullPrompt = TemplatePromptBuilder.webFetch(model.prompts())
                                                 .with("url", fetchedUrl)
                                                 .with("user_prompt", userPrompt)
                                                 .with("web_content", fetchedContent)
                                                 .build();
        log.logAIStart("webfetch-analysis", fullPrompt, Map.of("temperature", 0.7));
        long   aiStartTime = ticker.nanos();
        String aiResponse  = model.completions().complete(new PromptData("", fullPrompt),
                                                          new HashMap<>());
        long   aiDuration  = ticker.since(aiStartTime).toMillis();
        log.logAIComplete("webfetch-analysis", aiResponse, aiDuration);
        record(fetchedUrl, userPrompt, aiResponse, aiDuration);
        return aiResponse;
    }

    /** The whole exchange, for the debug log. */
    private void record(String fetchedUrl, String userPrompt, String aiResponse, long aiDuration) {
        log.logDebug(SOURCE, String.format("URL: %s", fetchedUrl));
        log.logDebug(SOURCE, String.format("USER_PROMPT: %s", userPrompt));
        log.logDebug(SOURCE, String.format("DURATION: %dms", aiDuration));
        log.logDebug(SOURCE, String.format("RESPONSE_LENGTH: %d characters",
                                           aiResponse != null ? aiResponse.length() : 0));
        log.logDebug(SOURCE, "=== AI ANALYSIS START ===");
        log.logDebug(SOURCE, aiResponse != null ? aiResponse : "<null>");
        log.logDebug(SOURCE, "=== AI ANALYSIS END ===");
    }
}
