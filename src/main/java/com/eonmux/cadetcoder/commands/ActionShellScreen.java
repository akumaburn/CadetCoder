package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.ai.parsing.CommandAliases;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.security.SecurityValidator;

import java.util.List;
import java.util.Optional;

/**
 * The shell commands a model's action would run, checked against the shell policy before it runs.
 *
 * <p>The command is NOT silently rewritten: {@code BashCommand} screens it again before running, so
 * executing a sanitised variant -- different from what the model requested -- would only mask intent
 * and run something nobody approved.</p>
 *
 * <p>A refusal the screen is UNSURE about is left to the gate rather than settled here, because that
 * is the case somebody is asked about: the model in the {@code auto} permission mode, the person at
 * the terminal in {@code ask}, and nobody in {@code allow}, where it goes ahead. Settling it in
 * advance would mean neither was ever asked. It is refused here only when nobody can be asked, and
 * what the screen refuses outright -- a line with no program, or one sandbox mode forbids -- is
 * always refused here, where the reason reaches the model one turn earlier and costs no process. A
 * command only the person may allow, such as a force push or one that runs {@code sudo}, is left to
 * the gate only when the person can be asked.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
final class ActionShellScreen {

    private ActionShellScreen() {
    }

    /**
     * Why the action may not run, if the shell policy refuses one of its commands outright.
     *
     * @param action     what the model asked for
     * @param safeguards the run's safety policy: the shell screen and the permission mode
     * @return the policy's reason, or empty when every command may go ahead or be put to someone
     */
    static Optional<String> refusalOf(AIAction action, Safeguards safeguards) {
        SecurityValidator validator = safeguards.rules();
        for (String shellCommand : shellCommandsIn(action)) {
            SecurityValidator.CommandScreening screening = validator.screenCommand(shellCommand);
            if (!screening.allowed() && !someoneCanDecide(screening, safeguards.modes())) {
                return Optional.of(screening.reason());
            }
        }
        return Optional.empty();
    }

    /** Whether a refusal is one the gate can still put to somebody. */
    private static boolean someoneCanDecide(SecurityValidator.CommandScreening screening,
                                            PermissionModes modes) {
        return screening.personOnly() ? CommandApproval.aPersonCanBeAsked()
                                      : screening.reconsiderable()
                                        && CommandApproval.aDecisionCanBeMade(modes);
    }

    /**
     * The shell command an action would run, whichever way it means to run it.
     *
     * <p>Both ways are screened, and both are read the way the command that runs them reads them,
     * so this command's own options -- a model that writes {@code bash -f awk ...} or
     * {@code job start -d "the build" mvn test} passes some -- are not mistaken for the program
     * about to run. A background job is if anything the one worth screening most carefully: nobody
     * waits for it and it runs for as long as it likes.</p>
     *
     * <p>One {@code job} action can start several commands, one per line, and every one of them is
     * screened: a screen shown only the first would let the rest through unread.</p>
     *
     * @param action what the model asked for
     * @return the command lines it would run, in order; empty when it runs no shell command
     */
    static List<String> shellCommandsIn(AIAction action) {
        String[] arguments = action.arguments();
        if (arguments.length == 0) {
            return List.of();
        }
        String verb = CommandAliases.canonicalize(action.command());
        if ("bash".equals(verb)) {
            String command = BashCommand.read(arguments).command();
            return command == null ? List.of() : List.of(command);
        }
        if ("job".equals(verb)) {
            return JobCommand.startedCommands(arguments);
        }
        return List.of();
    }
}
