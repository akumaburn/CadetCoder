package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.OutputCapture;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import com.eonmux.cadetcoder.util.FailureReason;
import java.io.IOError;

import java.util.Optional;

/**
 * Putting a question to the person at the terminal, and deciding what to do when there is nobody
 * there.
 *
 * <h2>Why the audience is decided here and not by the run loop</h2>
 *
 * <p>A step produces one prompt, and who it is addressed to settles two different things: whether
 * the model is asked, and -- when it cannot be a person -- what is answered on their behalf. Those
 * two decisions have to agree. When they lived apart, a confirmation could be recognised as the
 * user's to make in one place and answered by the model in the other, which is how a model came to
 * approve its own privileged action.</p>
 *
 * <h2>Why a missing answer is a denial and not a guess</h2>
 *
 * <p>Every default here is chosen for what it costs when it is wrong. Declining a confirmation
 * nobody was present to give cancels a step; approving one runs an action the user never sanctioned.
 * So a yes/no with no human behind it is always no.</p>
 *
 * <p>Immutable, and safe to use from any thread; which thread asks decides only whether a person
 * can be reached from it.</p>
 */
final class UserAsk {

    /**
     * Bounds re-prompting, preventing a busy-loop.
     *
     * <p>Covers both kinds of re-ask -- nothing typed, and something typed that does not answer the
     * question -- because a non-interactive source that keeps returning the same unusable line would
     * otherwise spin here forever.</p>
     */
    private static final int MAX_REPROMPTS = 100;

    /** Who drives this process. */
    private enum Driver {
        /** A person, who can be asked. */
        PERSON,
        /** Nobody: every question is answered as it is when nobody can be asked. */
        NOBODY
    }

    private final Driver        driver;
    /** Answers for the person when the permission mode lets the model decide. */
    private final StandInAnswer standIn;

    private UserAsk(Driver driver, StandInAnswer standIn) {
        this.driver  = driver;
        this.standIn = standIn;
    }

    /**
     * Asks for a process that a person started and drives.
     *
     * @param standIn answers for the person when the permission mode lets the model decide
     * @return the asker
     */
    static UserAsk ofPerson(StandInAnswer standIn) {
        return new UserAsk(Driver.PERSON, standIn);
    }

    /**
     * Asks for a process that nobody drives, so no question reaches a person.
     *
     * @param standIn answers for the person when the permission mode lets the model decide
     * @return the asker
     */
    static UserAsk ofNobody(StandInAnswer standIn) {
        return new UserAsk(Driver.NOBODY, standIn);
    }

    /**
     * Whether a step's next prompt is a question for the person at the terminal.
     *
     * <p>Only the PROMPT is examined. A command's output is data -- it can contain anything the
     * filesystem or a subprocess produced, including the literal text of this application's own
     * confirmation prompts -- so reading it as protocol let a {@code read} or {@code grep} over this
     * repository turn the model's instruction format into a question aimed at the user.</p>
     *
     * @param step the step that produced the prompt
     * @return {@code true} only when the prompt is genuinely addressed to the user
     */
    boolean requiresUserInput(IterativeCommand.StepResult step) {
        if (step == null) {
            return false;
        }
        IterativeCommand.StepResult.Audience declared = step.getAudience();
        if (declared != null) {
            // The producer said. Nothing in the text can override it, which is the whole point:
            // the text is partly data.
            return declared == IterativeCommand.StepResult.Audience.USER;
        }
        return QuestionWording.readsAsAQuestionForTheUser(step.getNextPrompt());
    }

    /**
     * Whether the calling thread may put a question to the person at the terminal.
     *
     * <p>Narrower than "this process is interactive" on purpose, and deliberately not folded into
     * it: that flag also selects a whole execution mode further up (a run with no initial prompt
     * skips LLM calls entirely when it is false), so widening it would stop a worker calling the
     * model at all. This asks a smaller question, at the point the question is asked rather than at
     * construction.</p>
     *
     * <p>A thread whose output is being collected cannot ask anything, because nobody will see it.
     * That is the real invariant, and it is what workers trip: a worker runs a full agent loop on a
     * background thread with {@link OutputCapture} installed, so its "User Input Required" heading
     * and the question itself go into that worker's transcript while only the bare input prompt
     * reaches the shell. The user was shown an unexplained {@code >>>} and asked to answer a question
     * they could not read. Worse, several workers run at once and each would seize the same single
     * prompt slot, so answering one released whichever had installed itself last and stranded the
     * rest -- which is what made an answered prompt look ignored and immediately re-asked.</p>
     *
     * @return {@code true} only when a question would actually reach a person who can answer it
     */
    boolean canAskUser() {
        return driver == Driver.PERSON && !OutputCapture.isCapturing();
    }

    /**
     * Asks the question, or answers it in the user's absence.
     *
     * <p>A question that cannot be asked or answered -- a console or input line that cannot be
     * read, or a failure while showing it -- does not end the run: it is logged, and the answer used
     * in its place is the one given when nobody can be asked, which declines any confirmation.</p>
     *
     * @param prompt the question
     * @param output the step's output, shown as context
     * @return what the next step should be given as the answer
     * @throws InputCancelled when the person typed {@code exit} or {@code quit} instead of answering
     */
    String getUserInput(String prompt, String output) {
        Optional<String> answer;
        try {
            answer = askOrAnswerInAbsence(prompt, output);
        } catch (RuntimeException | IOError e) {
            DebugLogger.getInstance().warn("UserAsk", "A question could not be asked", e);
            OutputFormatter.printWarning("Error getting user input: " + FailureReason.of(e));
            return getDefaultUserInput(prompt, output);
        }
        // An explicit user cancellation must abort the current step rather than be replaced by a
        // fabricated default selection. It propagates to the run loop's handler, which prints an
        // error and returns exit code 1.
        return answer.orElseThrow(InputCancelled::new);
    }

    /**
     * Shows the question, then asks it or answers it on the user's behalf.
     *
     * @return the answer, or empty when the person asked to cancel
     */
    private Optional<String> askOrAnswerInAbsence(String prompt, String output) {
        showQuestion(prompt, output);
        if (!canAskUser()) {
            return Optional.of(answerInAbsence(prompt, output));
        }
        UnifiedOutput.println();
        UnifiedOutput.flush();
        return askUntilAnswered(prompt);
    }

    private static void showQuestion(String prompt, String output) {
        OutputFormatter.printSubheader("User Input Required");

        if (output != null && !output.trim().isEmpty()) {
            OutputFormatter.printInfo("Context:");
            // Same policy as a step's own output: a step that read a large file put the entire
            // file on screen here, bypassing the hidden-output setting entirely.
            StepOutput.printForConsole(output);
        }

        OutputFormatter.printInfo("Prompt: " + prompt);
    }

    /**
     * The answer to a question nobody here can be asked.
     *
     * <p>In auto mode a question from a model's work is answered by the model, in a request of its
     * own; see {@link StandInAnswer}. What follows is printed into the step's output, so the model
     * doing the work reads what was answered and why.</p>
     */
    private String answerInAbsence(String prompt, String output) {
        if (standIn.answersNow()) {
            boolean yesOrNo = prompt != null && QuestionWording.isConfirmation(prompt.toLowerCase());
            Optional<StandInAnswer.Answer> answered = standIn.ask(
                    prompt, output,
                    yesOrNo ? StandInAnswer.Question.CONFIRMATION : StandInAnswer.Question.OPEN);
            if (answered.isPresent()) {
                return answered.get().text();
            }
        }
        // Both messages land in the collected output when this is a worker or a model's step, so
        // what was asked and what was assumed in its place is recorded.
        String defaultInput = getDefaultUserInput(prompt, output);
        OutputFormatter.printInfo((OutputCapture.isCapturing()
                ? "Nobody can be asked from here" : "Non-interactive mode")
                + ", so the default answer is used: '" + defaultInput + "'");
        return defaultInput;
    }

    /** Longest question kept on the input line itself; a longer one stays above it. */
    private static final int MAX_PROMPT_CHARS = 100;

    /**
     * The question, rendered onto the input line.
     *
     * @param question what is being asked
     * @return the input-line prompt, never bare
     */
    static String inputPrompt(String question) {
        if (question == null || question.isBlank()) {
            return ">>> ";
        }
        String flat = question.strip().replaceAll("\\s+", " ");
        if (flat.length() > MAX_PROMPT_CHARS) {
            // The whole question is printed above; the line only has to say which one it is.
            flat = flat.substring(0, MAX_PROMPT_CHARS - 1) + "…";
        }
        return flat + " >>> ";
    }

    /**
     * Asks through the TUI-aware {@link OutputRouter} until the answer fits the question.
     *
     * <p>{@code OutputRouter.getUserInput} blocks on the interactive shell's prompt line when the
     * TUI is active and transparently falls back to {@link System#console()} in plain CLI mode, so a
     * single implementation serves both, and a step in the shell asks the person rather than taking
     * a canned default.</p>
     *
     * <p>The question travels with the ask. Printed separately and asked for with a bare
     * {@code >>> }, it reaches the screen only while nothing is collecting this thread's output --
     * so a nested command left the user looking at a prompt for a question they never saw.</p>
     *
     * <p>An answer is announced only once it has been accepted. Reporting success and then handing
     * back something the next step would read differently is the mismatch this whole path had.
     * With no input source (EOF, a closed console) the default answer is used.</p>
     *
     * @return the accepted answer, or empty when the person typed {@code exit} or {@code quit}
     */
    private Optional<String> askUntilAnswered(String prompt) {
        OutputRouter router   = OutputRouter.getInstance();
        int          attempts = 0;
        while (true) {
            String typed = router.getUserInput(inputPrompt(prompt));
            if (typed == null) {
                return Optional.of(getDefaultUserInput(prompt, ""));
            }
            String userInput = typed.trim();
            if (isExitRequest(userInput)) {
                OutputFormatter.printInfo("User requested exit");
                return Optional.empty();
            }
            String complaint = complaintAbout(userInput, prompt);
            if (complaint == null) {
                OutputFormatter.printSuccess("User input: " + userInput);
                return Optional.of(userInput);
            }
            if (mustStopAsking(router, ++attempts)) {
                return Optional.of(getDefaultUserInput(prompt, ""));
            }
            UnifiedOutput.print(complaint + " (or 'exit' to cancel): ");
            UnifiedOutput.flush();
        }
    }

    /**
     * Whether the person asked to leave the question instead of answering it.
     *
     * <p>Checked BEFORE the answer is judged, so a way out exists from a question the user cannot
     * or does not want to answer. Judging first would reject "exit" at a yes/no prompt and ask
     * again, which is a loop with no door.</p>
     */
    private static boolean isExitRequest(String userInput) {
        return userInput.equalsIgnoreCase("exit") || userInput.equalsIgnoreCase("quit");
    }

    /** @return what to say before asking again, or {@code null} when the answer is acceptable */
    private String complaintAbout(String userInput, String prompt) {
        return userInput.isEmpty()
                ? "Please enter a valid choice"
                : rejectionReason(userInput, prompt);
    }

    /**
     * Whether to give up re-asking and use the default answer.
     *
     * <p>Input cannot be obtained, the thread was interrupted, or the question has been asked too
     * many times. The last guard protects against a stopped TUI runner that returns empty
     * immediately instead of blocking, which would otherwise busy-loop.</p>
     */
    private static boolean mustStopAsking(OutputRouter router, int attempts) {
        return !router.canPrompt() || Thread.currentThread().isInterrupted()
               || attempts > MAX_REPROMPTS;
    }

    /**
     * Whether an answer actually answers the question.
     *
     * <h2>Why this rejects rather than warns</h2>
     *
     * <p>Downstream reads anything that is not yes as a refusal, so an answer that only drew a
     * warning would be a silent denial: the user told their answer was wrong and then had it acted
     * on anyway, as the opposite of what they might have meant.</p>
     *
     * <h2>What is NOT policed here</h2>
     *
     * <p>Numbered choices. This method knows the question's wording and nothing about how many
     * options the caller offered, so a range check here would refuse a perfectly good "11" when
     * eleven files were listed. It validates only what the wording settles -- which is yes and
     * no.</p>
     *
     * @param input  what the user typed, already trimmed and known non-empty
     * @param prompt the question they were asked
     * @return {@code null} when the answer is acceptable, otherwise what to say before asking again
     */
    String rejectionReason(String input, String prompt) {
        String question = prompt == null ? "" : prompt.toLowerCase();
        boolean yesOrNo = QuestionWording.isConfirmation(question)
                          || QuestionWording.mentionsYesAndNo(question);
        if (!yesOrNo) {
            return null;
        }
        // "true"/"false" would be read downstream as a refusal, because the test there is for
        // "yes". Anything but a plain yes or no is asked again instead.
        if (input.toLowerCase().matches("y|yes|n|no")) {
            return null;
        }
        return "Please answer yes or no";
    }

    /**
     * What to answer when the question cannot reach anyone.
     *
     * @param prompt the question
     * @param output the step's output; retained for the signature, deliberately not examined
     * @return the answer to hand to the next step
     */
    String getDefaultUserInput(String prompt, String output) {
        // The OUTPUT is not read, only the prompt. It is data -- a file this tool just printed, a
        // subprocess's stderr -- and reading it here decided what to ANSWER on behalf of the user
        // based on text neither of them wrote. Reading this repository was enough to find "(yes/no)"
        // in it. The parameter stays for the signature; see requiresUserInput for the same fix.
        return UnattendedAnswer.chooseAndAnnounce(prompt);
    }
}
