package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;

/**
 * The answer given to a question that cannot reach anyone, and the line that says so.
 *
 * <p>Every default here is chosen for what it costs when it is wrong. Declining a confirmation
 * nobody was present to give cancels a step; approving one runs an action the user never
 * sanctioned. So a yes/no with no human behind it is always no.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class UnattendedAnswer {

    private UnattendedAnswer() {
    }

    /**
     * What to answer when the question cannot reach anyone, after saying on the console what was
     * chosen.
     *
     * <p>Confirmation and permission prompts default to a SAFE DENIAL. Auto-approving would bypass
     * requireConfirmation gates (e.g. WebFetch's SSRF confirmation or an agent execution prompt)
     * and run actions the user never sanctioned. The downstream steps treat anything other than
     * yes/y as a refusal, so "no" cleanly cancels. A bare yes/no with no marker is still a
     * permission question, and still denied.</p>
     *
     * <p>A numbered choice is answered with the first option, and only when the prompt actually
     * offers numbered options.</p>
     *
     * <p>Anything else is left unanswered. Answering "1" to it would answer a free-text question
     * ("what would you like me to do?") with the digit 1, and an agent takes that as its task; a
     * test like {@code contains("1") && contains("2")} against the prompt and the command output
     * would reach that for almost anything, since any timestamp, line count or file size
     * satisfies it. An empty answer is the honest one: every command that
     * asks a question already treats a blank reply as "not answered" and cancels that step
     * cleanly.</p>
     *
     * @param prompt the question; may be {@code null}
     * @return the answer to hand to the next step
     */
    static String chooseAndAnnounce(String prompt) {
        String question = prompt == null ? "" : prompt.toLowerCase();
        if (QuestionWording.isConfirmation(question)) {
            OutputFormatter.printWarning("No one to ask: declining confirmation (safe default)");
            return "no";
        }
        if (question.contains("option 1") && question.contains("option 2")) {
            return chooseFirstOption(question);
        }
        if (question.contains("file number") || question.contains("please select")) {
            OutputFormatter.printInfo("No one to ask: choosing the first option");
            return "1";
        }
        if (QuestionWording.mentionsYesAndNo(question)) {
            OutputFormatter.printInfo("No one to ask: answering no (safe default)");
            return "no";
        }
        OutputFormatter.printWarning("No one to ask, and no sensible default: leaving it unanswered");
        return "";
    }

    /**
     * Picks option 1 of a numbered choice, naming why. For a file selection, source is preferred
     * over generated output, and option 1 is the source in the choices the commands offer.
     */
    private static String chooseFirstOption(String question) {
        if (question.contains("src/main/java") && question.contains("target/site")) {
            OutputFormatter.printInfo("No one to ask: choosing option 1 (source code)");
        } else if (question.contains(".java") && question.contains(".html")) {
            OutputFormatter.printInfo("No one to ask: choosing the Java source file");
        } else {
            OutputFormatter.printInfo("No one to ask: choosing option 1");
        }
        return "1";
    }
}
