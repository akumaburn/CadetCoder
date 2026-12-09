package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.OutputCapture;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.util.FailureReason;

import java.io.IOError;


/**
 * Who answers when a shell command needs approval.
 *
 * <h2>The three modes</h2>
 *
 * <p>The mode is the session's {@link PermissionModes#approval() permission mode}, which the person
 * changes with {@code Shift+Tab} or {@code /permissions}.</p>
 *
 * <p>{@code auto} asks the model, through the {@link SafetyCheck}, and is the default. It suits a long agentic run whose commands
 * are routine, where a question per command is a question that stops being read. What the model
 * does not approve is put to the person, so the person is asked only about the commands in
 * doubt.</p>
 *
 * <p>{@code ask} asks the person at the terminal, so no command runs on the model's word alone. It
 * asks during an agent step too; see {@link #askThePerson}. Inside a worker nobody can be asked,
 * so a command there that needs approval is refused.</p>
 *
 * <p>{@code allow} asks nobody: what needs approval goes ahead. It is the person saying yes in
 * advance to every question this class would put, and it answers none of the questions only the
 * person may answer.</p>
 *
 * <h2>What a mode cannot change</h2>
 *
 * <p>No mode answers for a command the static screens hold for the person. A line that runs
 * {@code rm} or {@code sudo}, names a credential file or writes into {@code /etc} is put to the
 * person at the terminal in every mode, because of what it does: the model that proposed it does
 * not get to approve it through another model, and {@code allow} is not a yes to it. The modes
 * answer where {@link SecurityValidator.CommandScreening#reconsiderable()} says the screen could
 * not tell -- a program built out of a variable, a script file whose contents cannot be read, a
 * command sent to the background -- and the ordinary confirmation
 * {@code security.requireConfirmation} asks for.</p>
 *
 * <h2>Nothing is refused while a person can be asked</h2>
 *
 * <p>Under {@code auto}, a command the model approves runs, and one it does not approve is put to
 * the person with the model's reason. A refusal is final only when nobody can be asked, as in a
 * worker, or when the person set it up: read-only mode, and sandbox mode's list of programs.</p>
 *
 * <h2>Why a denial is the answer to everything that goes wrong</h2>
 *
 * <p>The model is being asked to stand in for a person's consent. A call that fails, times out, or
 * comes back in a shape this cannot read has not given consent, and treating any of those as
 * approval would make an unreachable provider the most permissive configuration there is. The
 * denial then goes to the person like any other.</p>
 */
public final class CommandApproval {

    /** System property that overrides the configured mode for one run. */
    public static final String PROPERTY = "cadet.commandApproval";

    /** Who is asked. */
    public enum Mode {
        /** The person at the terminal. */
        MANUAL,
        /** The model. */
        AUTO,
        /** Nobody: the answer is yes. */
        ALLOW
    }

    /**
     * What was decided, and why.
     *
     * @param allowed whether the command may run
     * @param reason  the words to show for it; never empty
     */
    public record Decision(boolean allowed, String reason) {

        /** @return approval, with the reason given for it */
        public static Decision allow(String reason) {
            return new Decision(true, reason == null || reason.isBlank() ? "approved" : reason.trim());
        }

        /** @return a refusal, with the reason given for it */
        public static Decision deny(String reason) {
            return new Decision(false, reason == null || reason.isBlank() ? "refused" : reason.trim());
        }
    }

    private CommandApproval() {
    }

    /**
     * @param modes the run's permission modes
     * @return who is asked when a command needs approval
     */
    public static Mode mode(PermissionModes modes) {
        // The person's choice in this session outranks the property, which sets a mode for a run
        // before anyone has chosen one.
        String override = System.getProperty(PROPERTY);
        if (!modes.isChosen() && override != null && !override.isBlank()) {
            return of(PermissionMode.parse(override).orElse(PermissionMode.ASK));
        }
        return of(modes.approval());
    }

    private static Mode of(PermissionMode mode) {
        switch (mode) {
            case AUTO:
                return Mode.AUTO;
            case ALLOW:
                return Mode.ALLOW;
            case ASK:
            case READ_ONLY:
            default:
                return Mode.MANUAL;
        }
    }

    /**
     * @param modes the run's permission modes
     * @return whether the model answers approval questions
     */
    public static boolean isAuto(PermissionModes modes) {
        return mode(modes) == Mode.AUTO;
    }

    /**
     * @param modes the run's permission modes
     * @return whether what needs approval goes ahead without anyone being asked
     */
    public static boolean isAllow(PermissionModes modes) {
        return mode(modes) == Mode.ALLOW;
    }

    /**
     * Whether a question about a command would be answered now by somebody, or by the mode.
     *
     * @param modes the run's permission modes
     * @return {@code true} under {@code auto} and {@code allow}, and under {@code ask} when a
     *         person can be asked
     */
    public static boolean aDecisionCanBeMade(PermissionModes modes) {
        return mode(modes) != Mode.MANUAL || aPersonCanBeAsked();
    }

    /**
     * Whether a question put now would reach somebody who can answer it.
     *
     * <p>A worker is the case where nobody is there. Its output is collected into its own
     * transcript rather than displayed, and nobody is watching that transcript as it is written, so
     * a question asked from inside one is never seen.</p>
     *
     * <p>An agent step in the shell is NOT that case, though its output is collected in the same
     * way so the model can read what a command said. The user is watching the run happen. Treating
     * the collection itself as "nobody is there" refused every unscreened command of every agent
     * run with "no one could be asked", while the person who could have answered sat looking at
     * it.</p>
     *
     * @return whether a person can be asked
     */
    public static boolean aPersonCanBeAsked() {
        return !WorkerPool.insideWorker() && OutputRouter.getInstance().canPrompt();
    }

    /**
     * Puts one command to the person at the terminal.
     *
     * <p>Asked outside the step's output capture, so the question is drawn on the screen and the
     * answer comes from the shell's input line. Printed there too: a bare "Run it anyway?" with the
     * reason filed into the step's transcript is a question with its subject missing.</p>
     *
     * @param command the command line as it will be run
     * @param concern what the static screens could not settle, or {@code null} when this is the
     *                ordinary confirmation {@code security.requireConfirmation} asks for
     * @return whether the person allowed it
     */
    public static boolean askThePerson(String command, String concern) {
        boolean unscreened = concern != null && !concern.isBlank();
        return askThePerson(unscreened ? "This command could not be checked: " + concern.strip() : null,
                            command, unscreened ? "Run it anyway?" : "Execute this command?");
    }

    /**
     * Puts one yes-or-no question to the person at the terminal, never to the model.
     *
     * <p>For an act that only the person may approve, such as a force push, whatever the
     * permission mode is.</p>
     *
     * <p>Fails closed: a question that cannot be put or answered -- a console that cannot be read,
     * a shell that stopped while asking -- has not been answered yes. It is logged, the person is
     * told, and the answer is no.</p>
     *
     * @param warning  what to say first, or {@code null}
     * @param subject  what the question is about, printed with it
     * @param question the question
     * @return whether the person said yes; {@code false} when nobody can be asked or the question
     *         could not be put
     */
    public static boolean askThePerson(String warning, String subject, String question) {
        try {
            if (!aPersonCanBeAsked()) {
                return false;
            }
            return OutputCapture.outsideCapture(() -> {
                if (warning != null) {
                    OutputFormatter.printWarning(warning);
                }
                // The subject is named here rather than left to the caller: the caller's own header
                // went into the step's capture, so on screen the question would have no subject.
                OutputFormatter.printInfo(subject == null ? "" : subject.strip());
                return OutputRouter.getInstance().getConfirmation(question);
            });
        } catch (RuntimeException | IOError unasked) {
            DebugLogger.getInstance().warn("CommandApproval", "A question could not be put to the person",
                                           unasked);
            OutputFormatter.printWarning("The question could not be put to you ("
                                         + FailureReason.of(unasked) + "), so the answer is no.");
            return false;
        }
    }
}
