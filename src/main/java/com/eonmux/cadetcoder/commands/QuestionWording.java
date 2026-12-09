package com.eonmux.cadetcoder.commands;

/**
 * What the wording of a step's prompt says about who it is for and what kind of answer it wants.
 *
 * <p>Every method reads the prompt only. A command's output is data -- it can contain anything the
 * filesystem or a subprocess produced, including the literal text of this application's own
 * confirmation prompts -- so it is never consulted here.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class QuestionWording {

    private QuestionWording() {
    }

    /**
     * The fallback for a step that did not declare its audience.
     *
     * <p>A guess, and named as one. It survives only for the commands that have not been converted
     * to declare, and it is safe for them because none of them embed captured command output in a
     * prompt -- the one that did is {@code ChatCommand}, and it declares. Reading the phrasing was
     * never a sound way to decide this; see {@link IterativeCommand.StepResult.Audience}.</p>
     *
     * <p>A prompt that asks for an action block, a {@code SUCCESS:} line, or one of
     * retry/skip/stop is addressed to the model whatever else it contains. That check comes first,
     * because the phrases below are matched against a prompt that quotes the user's own request back
     * to it: a request such as "please specify the config format" would otherwise be read as the
     * application asking the user to specify something.</p>
     *
     * <p>The bias is deliberate and asymmetric. Mistaking a model prompt for a user one wastes the
     * user's attention; mistaking a user CONFIRMATION for a model one would hand the model the
     * decision on its own privileged action, so a yes/no is never quietly routed to the LLM.</p>
     *
     * @param prompt the next prompt the step produced
     * @return {@code true} when the phrasing reads as a question aimed at the user
     */
    static boolean readsAsAQuestionForTheUser(String prompt) {
        if (prompt == null || prompt.isBlank()) {
            return false;
        }
        String text = prompt.toLowerCase();

        if (isAddressedToModel(text)) {
            return false;
        }

        return isConfirmation(text) ||
               text.contains("please select") ||
               text.contains("please specify") ||
               text.contains("which file would you like") ||
               text.contains("file number") ||
               text.contains("option 1") ||
               text.contains("option 2") ||
               (text.contains("found multiple files") && text.contains("number"));
    }

    /**
     * Whether the given (already lower-cased) prompt text is a yes/no confirmation or permission
     * prompt. These must never be auto-approved by the LLM or by a fabricated default.
     *
     * @param question the prompt, lower-cased
     * @return whether it asks for a confirmation
     */
    static boolean isConfirmation(String question) {
        // Matched up to the option list rather than to its closing bracket, because a confirmation
        // that offers a third way out is still a confirmation: "(yes/no/modify)" -- the form the
        // three commands that rewrite a file ask in -- contains none of "(yes/no)", "(y/n)" or
        // "yes/no)", so the one question in this tool that authorises overwriting somebody's work
        // was the one this did not recognise, and it was put to the model to answer.
        return question.contains("(yes/no") ||
               question.contains("(y/n") ||
               question.contains("yes/no)");
    }

    /**
     * Whether the given (already lower-cased) prompt mentions both yes and no without the
     * bracketed marker of a confirmation.
     *
     * @param question the prompt, lower-cased
     * @return whether the words yes and no both appear in it
     */
    static boolean mentionsYesAndNo(String question) {
        return question.contains("yes") && question.contains("no");
    }

    /**
     * Whether a prompt names the response protocol only the model can satisfy.
     *
     * <p>Positive identification rather than a heuristic: these are the exact contracts the chat and
     * agent loops state in the prompts they build.</p>
     */
    private static boolean isAddressedToModel(String lowerCasePrompt) {
        return lowerCasePrompt.contains("action_start")
               || lowerCasePrompt.contains("action_end")
               || lowerCasePrompt.contains("success:")
               || lowerCasePrompt.contains("task_complete")
               || lowerCasePrompt.contains("'retry'")
               || lowerCasePrompt.contains("provide another action block");
    }
}
