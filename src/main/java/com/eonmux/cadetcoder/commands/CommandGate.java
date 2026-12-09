package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.ai.SafetyCheck;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.Objects;
import java.util.Optional;

/**
 * Everything that has to be true before a shell command is allowed to run.
 *
 * <h2>Why two commands share one gate</h2>
 *
 * <p>{@code bash} runs a command and waits for it; {@code job start} runs one and does not. That is
 * the whole difference, and it has nothing to do with whether the command may run at all. Written
 * twice, the two would answer differently the first time either was changed -- and the difference
 * would be that the way of running a command which nobody is watching, for as long as it likes, was
 * the one screened less carefully. {@link SecurityValidator} already exists so that this tool and
 * the screen the model's proposals pass through cannot disagree; this is the same argument one
 * level up.</p>
 *
 * <h2>Why it is two steps and not one</h2>
 *
 * <p>The screen asks whether the command is allowed. The confirmation asks whether the person wants
 * it run. Between them each caller prints what it is about to do, which is the last thing shown
 * before a question that may be put to somebody. Folded into one call, the question would come
 * before the announcement of what it was about.</p>
 */
final class CommandGate {

    /**
     * What a gate decided.
     *
     * @param allowed        whether the caller may carry on
     * @param exitCode       what to return when it may not; meaningless when it may
     * @param alreadyApproved whether somebody has already said yes, so the confirmation below must
     *                        not ask the same question again
     */
    record Verdict(boolean allowed, int exitCode, boolean alreadyApproved) {

        /** The caller may carry on, and nobody has said yes yet. */
        static Verdict carryOn() {
            return new Verdict(true, 0, false);
        }

        /** The caller may carry on, because somebody has already said yes. */
        static Verdict approved() {
            return new Verdict(true, 0, true);
        }

        static Verdict stop(int exitCode) {
            return new Verdict(false, exitCode, false);
        }
    }

    /**
     * One shell command put to the gate.
     *
     * @param command     the shell command line, joined as it will be run
     * @param description what the caller said it is for, or {@code null}
     * @param force       whether the argument list answered the confirmation in advance
     */
    record Request(String command, String description, boolean force) {
    }

    /** Said when the permission mode is ask and nobody is there to answer. */
    static final String NOBODY_TO_ASK =
            "No one could be asked. Set the permission mode to auto, with Shift+Tab, /permissions "
            + "auto or security.commandApproval, to have the model decide instead.";

    /** The run's safety policy: the shell screen, the security settings and the mode. */
    private final Safeguards  safeguards;
    /** The model, asked whether a command may run when the permission mode is auto. */
    private final SafetyCheck check;

    /**
     * @param safeguards the run's safety policy
     * @param check      the model, asked whether a command may run when the permission mode is
     *                   auto
     */
    CommandGate(Safeguards safeguards, SafetyCheck check) {
        this.safeguards = Objects.requireNonNull(safeguards, "safeguards");
        this.check      = Objects.requireNonNull(check, "check");
    }

    /**
     * The option a command line starts with, when it starts with one.
     *
     * <p>The line runs as {@code bash -c <line>}, and bash reads a line that starts with
     * {@code -} as more of its own options. {@code -n script.sh}, written for {@code bash -n
     * script.sh}, failed with "bash: - : invalid option", which says nothing about the cause, and
     * it was first sent to the safety check, which spent most of a minute on a line that could
     * not run.</p>
     *
     * @param command the line as it will be run
     * @return the first word when it is an option, otherwise {@code null}
     */
    static String optionInPlaceOfProgram(String command) {
        String line = command == null ? "" : command.strip();
        if (!line.startsWith("-")) {
            return null;
        }
        int end = 0;
        while (end < line.length() && !Character.isWhitespace(line.charAt(end))) {
            end++;
        }
        return line.substring(0, end);
    }

    /**
     * How a screening is logged: a line the screen could not read waits for a person or the
     * safety check, and only their answer allows or refuses it.
     */
    private static SecurityOutcome outcomeOf(SecurityValidator.CommandScreening screening) {
        if (screening.allowed()) {
            return SecurityOutcome.ALLOWED;
        }
        return screening.personOnly() || screening.reconsiderable()
               ? SecurityOutcome.SENT_FOR_REVIEW : SecurityOutcome.BLOCKED;
    }

    /**
     * Whether {@code --force} came from the person this gate would otherwise interrupt.
     *
     * <h2>Why a model's --force is not one</h2>
     *
     * <p>The flag means "the user has already said yes", which is why it skips the question. It is
     * parsed off the argument list, and on the agentic path that list is written by the model:
     * {@code bash -f ./deploy.sh} then answers the gate's question on the user's behalf, with the
     * user never asked and the run never told. The model is a participant in the session, not the
     * person the confirmation is for, so the flag is ignored when the command came from one --
     * {@link ModelDispatch} is the seam that already knows which it was.</p>
     *
     * <p>The screen itself is unchanged. A model's command is still screened, still judged
     * automatically where that is configured, and still refused where the line cannot be read and
     * nobody can be asked. What it cannot do is skip the asking.</p>
     *
     * @param log     where the audit trail goes
     * @param request the command, and whether its argument list carried the flag
     * @return whether to honour it
     */
    private static boolean personsForce(LoggingCommandSupport log, Request request) {
        boolean honoured = request.force() && ModelDispatch.forceCounts();
        if (request.force() && !honoured) {
            log.logSecurityEvent("FORCE_IGNORED",
                    "Ignoring --force on a command a model asked for: " + request.command(), SecurityOutcome.BLOCKED);
        }
        return honoured;
    }

    /**
     * Screens a command against the shell policy.
     *
     * @param log     where the audit trail goes
     * @param request the command, what it is for, and whether the confirmation was answered in
     *                advance
     * @return whether to carry on, and who has already said yes
     */
    Verdict screen(LoggingCommandSupport log, Request request) {
        Request asked = new Request(request.command(), request.description(),
                                    personsForce(log, request));
        Optional<Verdict> refused = refusedUnread(log, asked.command());
        if (refused.isPresent()) {
            return refused.get();
        }
        SecurityValidator.CommandScreening screening = screening(log, asked.command());
        if (screening.allowed()) {
            return Verdict.carryOn();
        }
        if (screening.personOnly()) {
            return CommandConsent.askOnlyThePerson(log, asked.command(), screening.reason());
        }
        if (!screening.reconsiderable()) {
            return blocked(screening.reason());
        }
        return unreadLine(log, asked, screening.reason());
    }

    /**
     * Reads a line with the shell policy, and records what it found.
     *
     * <p>One screen, which says what it found rather than only that it found something. The
     * credential, network, denylist and path rules all live inside it, so this command and the
     * screen the model's proposals pass through cannot disagree about what may run.</p>
     *
     * @param log     where the audit trail goes
     * @param command the shell command line
     * @return what the screen found
     */
    private SecurityValidator.CommandScreening screening(LoggingCommandSupport log,
                                                                String command) {
        SecurityValidator.CommandScreening screening = safeguards.rules().screenCommand(command);
        log.logSecurityEvent("COMMAND_VALIDATION",
                "Command validation for: " + command
                + (screening.allowed() ? "" : " (" + screening.reason() + ")"),
                outcomeOf(screening));
        return screening;
    }

    /**
     * Refuses a command the screen objected to, which nobody may allow.
     *
     * @param reason what the screen found
     * @return the refusal
     */
    private Verdict blocked(String reason) {
        OutputFormatter.printError("Command blocked by security policy: " + reason);
        if (safeguards.settings().isSandboxMode()) {
            OutputFormatter.printInfo("Sandbox mode is enabled. Only safe commands are allowed.");
        }
        return Verdict.stop(1);
    }

    /**
     * Refuses a command that cannot run at all, before the screen reads it.
     *
     * @param log     where the audit trail goes
     * @param command the shell command line
     * @return the refusal, or empty when the screen should read the line
     */
    private Optional<Verdict> refusedUnread(LoggingCommandSupport log, String command) {
        if (safeguards.readOnly().isEnabled()) {
            log.logSecurityEvent("READ_ONLY_MODE_CHECK", "Command execution in read-only mode", SecurityOutcome.BLOCKED);
            safeguards.readOnly().refuse("run commands");
            return Optional.of(Verdict.stop(1));
        }
        String option = optionInPlaceOfProgram(command);
        if (option != null) {
            OutputFormatter.printError("The command starts with the option '" + option
                    + "', and a shell command starts with the program it runs. Name the program "
                    + "first: to pass " + option + " to bash, the command is 'bash " + command.strip()
                    + "'.");
            return Optional.of(Verdict.stop(1));
        }
        return Optional.empty();
    }

    /**
     * Decides a line the screen could not read rather than objected to: somebody decides.
     *
     * @param log     where the audit trail goes
     * @param request the command, with a {@code force} that counts only when the person gave it
     * @param reason  what the screen could not settle
     * @return whether to carry on
     */
    private Verdict unreadLine(LoggingCommandSupport log, Request request, String reason) {
        if (CommandApproval.isAllow(safeguards.modes())) {
            log.logSecurityEvent("COMMAND_APPROVAL",
                    "Allowed by the permission mode: " + request.command() + " (" + reason + ")", SecurityOutcome.ALLOWED);
            OutputFormatter.printInfo("Running without review, since the permission mode is allow: "
                                      + reason);
            return Verdict.approved();
        }
        if (CommandApproval.isAuto(safeguards.modes())) {
            return CommandConsent.judged(log, request, reason, check);
        }
        if (request.force()) {
            // --force is the user having said yes in advance, which is the same person this would
            // otherwise interrupt.
            OutputFormatter.printWarning("Running an unscreened command because --force was given: "
                                         + reason);
            return Verdict.approved();
        }
        return CommandConsent.askedAboutUnreadLine(log, request.command(), reason);
    }


    /**
     * Puts the command to whoever decides whether it should run.
     *
     * @param log      where the audit trail goes
     * @param request  the command, what it is for, and whether the confirmation was answered in
     *                 advance
     * @param screened what {@link #screen} decided, which allowed the command
     * @return whether to carry on
     */
    Verdict confirm(LoggingCommandSupport log, Request request, Verdict screened) {
        SecurityConfig security = safeguards.settings();
        boolean                      force    = personsForce(log, request);
        if (!security.isRequireConfirmation() || force || screened.alreadyApproved()) {
            return screened.alreadyApproved() ? Verdict.approved() : Verdict.carryOn();
        }
        if (CommandApproval.isAllow(safeguards.modes())) {
            // The person said yes in advance to the question this would put to them.
            return Verdict.approved();
        }

        if (CommandApproval.isAuto(safeguards.modes())) {
            // Auto approval exists for the runs nobody is watching. A worker's question reaches no
            // one and was answered "no" by the code that noticed as much, so the step was lost
            // without anyone deciding anything; here the model decides it.
            return CommandConsent.judged(log, request, null, check);
        }
        return CommandConsent.askedToConfirm(log, request.command());
    }

}
