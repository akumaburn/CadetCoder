package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.ai.SafetyCheck;
import com.eonmux.cadetcoder.commands.CommandGate.Verdict;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;

/**
 * The questions {@link CommandGate} puts to whoever decides whether a shell command runs: the
 * person, or the safety check when the permission mode is auto.
 *
 * <p>Each question is logged before it is asked and its answer after, and the answer is printed
 * into the step's output, so the model doing the work knows the command ran or why it did not.
 * Which question a command needs is the gate's decision, not this class's.</p>
 */
final class CommandConsent {

    private CommandConsent() {
    }

    /**
     * Puts a line the screen could not read to the person, when there is one to ask.
     *
     * @param log     where the audit trail goes
     * @param command the shell command line
     * @param reason  what the screen could not settle
     * @return whether to carry on
     */
    static Verdict askedAboutUnreadLine(LoggingCommandSupport log, String command, String reason) {
        if (!CommandApproval.aPersonCanBeAsked()) {
            OutputFormatter.printError("Command blocked by security policy: " + reason);
            OutputFormatter.printInfo(CommandGate.NOBODY_TO_ASK);
            return Verdict.stop(1);
        }
        log.logUserInteraction("CONFIRMATION_REQUIRED",
                "Requesting user approval for an unscreened command: " + command);
        if (!CommandApproval.askThePerson(command, reason)) {
            log.logUserInteraction("CONFIRMATION_DENIED", "User denied an unscreened command");
            OutputFormatter.printInfo("Command execution cancelled");
            return Verdict.stop(ExitCode.INTERRUPTED);
        }
        log.logUserInteraction("CONFIRMATION_GRANTED", "User approved an unscreened command");
        return Verdict.approved();
    }

    /**
     * Asks the safety check, and puts a command it does not allow to the person.
     *
     * <h2>Why a denial is not the end</h2>
     *
     * <p>Under {@code auto} the safety check answers so that the person is not asked about routine
     * work. Its "no" is the model's doubt, not the person's decision, and refusing on it stopped
     * work the person would have allowed while they sat watching. The person decides instead,
     * with the check's reason in front of them. Only when nobody can be asked, as in a worker, is
     * the denial final.</p>
     *
     * <p>What the person answered is printed into the step's output, so the model doing the work
     * knows the command ran or why it did not.</p>
     *
     * @param log      where the audit trail goes
     * @param request  the shell command line, and what the caller said it is for
     * @param concern  what the screen could not settle, or {@code null}
     * @param check    the model, asked whether the command may run
     * @return whether to carry on
     */
    static Verdict judged(LoggingCommandSupport log, CommandGate.Request request, String concern,
                          SafetyCheck check) {
        String                   command = request.command();
        CommandApproval.Decision verdict = check.judge(command, request.description(), concern);
        log.logSecurityEvent("COMMAND_APPROVAL",
                "Automatic approval for: " + command + " (" + verdict.reason() + ")",
                verdict.allowed() ? SecurityOutcome.ALLOWED : SecurityOutcome.BLOCKED);
        if (verdict.allowed()) {
            OutputFormatter.printInfo("Safety check allowed this command: " + verdict.reason());
            return Verdict.approved();
        }
        if (!CommandApproval.aPersonCanBeAsked()) {
            OutputFormatter.printError("Command refused by the safety check: " + verdict.reason()
                                       + ". No one could be asked to allow it instead.");
            return Verdict.stop(1);
        }
        return overrulingTheCheck(log, command, verdict.reason());
    }

    /**
     * Asks the person whether to run a command the safety check did not allow.
     *
     * @param log     where the audit trail goes
     * @param command the shell command line
     * @param reason  why the safety check did not allow it
     * @return whether to carry on
     */
    private static Verdict overrulingTheCheck(LoggingCommandSupport log, String command,
                                              String reason) {
        log.logUserInteraction("CONFIRMATION_REQUIRED",
                "The safety check did not allow, so the person is asked: " + command);
        if (CommandApproval.askThePerson("The safety check did not allow this: " + reason
                                         + ".", command, "Run it anyway?")) {
            log.logUserInteraction("CONFIRMATION_GRANTED",
                    "The person allowed what the safety check did not: " + command);
            OutputFormatter.printInfo("The safety check did not allow this command ("
                                      + reason + "), and the user allowed it.");
            return Verdict.approved();
        }
        log.logUserInteraction("CONFIRMATION_DENIED",
                "The person declined what the safety check did not allow: " + command);
        OutputFormatter.printInfo("The user declined this command. The safety check's reason: "
                                  + reason);
        return Verdict.stop(ExitCode.INTERRUPTED);
    }

    /**
     * Puts a command only the person may allow to the person, whatever else would decide.
     *
     * <p>Neither the model under {@code auto} approval nor a {@code --force} given in advance answers
     * this: the command can discard work that exists nowhere else, so the person sees it first.</p>
     *
     * @param log     where the audit trail goes
     * @param command the shell command line
     * @param reason  what the screen found
     * @return whether to carry on
     */
    static Verdict askOnlyThePerson(LoggingCommandSupport log, String command, String reason) {
        log.logUserInteraction("CONFIRMATION_REQUIRED", "Only the person may allow: " + command);
        if (CommandApproval.askThePerson("Only you can allow this: " + reason + ".", command,
                                         "Run it?")) {
            log.logUserInteraction("CONFIRMATION_GRANTED", "The person allowed: " + command);
            return Verdict.approved();
        }
        if (!CommandApproval.aPersonCanBeAsked()) {
            log.logSecurityEvent("PERSON_ONLY_REFUSED", "Nobody could be asked about: " + command, SecurityOutcome.BLOCKED);
            OutputFormatter.printError("Command blocked: " + reason + ", and nobody can be asked to "
                                       + "allow it. Only the user can run it.");
            return Verdict.stop(1);
        }
        log.logUserInteraction("CONFIRMATION_DENIED", "The person declined: " + command);
        OutputFormatter.printInfo("The user declined this command, which needed their approval "
                                  + "because " + reason + ".");
        return Verdict.stop(ExitCode.INTERRUPTED);
    }

    /**
     * Asks the person to confirm a command the screen allowed.
     *
     * @param log     where the audit trail goes
     * @param command the shell command line
     * @return whether to carry on
     */
    static Verdict askedToConfirm(LoggingCommandSupport log, String command) {
        log.logUserInteraction("CONFIRMATION_REQUIRED",
                "Requesting user confirmation for command: " + command);
        // Asked through CommandApproval rather than the router directly, because an agent step runs
        // with its output collected: the question had been filed into the step's transcript instead
        // of drawn on the screen, and the gate then answered "no" on behalf of a user who was
        // watching the run and was never shown anything.
        if (!CommandApproval.askThePerson(command, null)) {
            log.logUserInteraction("CONFIRMATION_DENIED", "User denied command execution");
            OutputFormatter.printInfo("Command execution cancelled");
            if (!CommandApproval.aPersonCanBeAsked()) {
                // The step was lost without anybody deciding anything, which reads as a refusal
                // nobody made. Name the setting that puts the decision somewhere.
                OutputFormatter.printInfo(CommandGate.NOBODY_TO_ASK);
            }
            // A denied or unobtainable confirmation means the command never ran, which is the same
            // ending as one the user took back: reported apart from both success and failure.
            return Verdict.stop(ExitCode.INTERRUPTED);
        }
        log.logUserInteraction("CONFIRMATION_GRANTED", "User approved command execution");
        return Verdict.approved();
    }
}
