package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.security.SecurityValidator.CommandScreening;

import java.util.List;
import java.util.function.Predicate;

import static com.eonmux.cadetcoder.security.ScreeningVerdicts.firstDoubt;
import static com.eonmux.cadetcoder.security.ScreeningVerdicts.isRefusal;

/**
 * Screens a shell command line, and says why when it will not do.
 *
 * <p>The line is taken apart by {@link ShellCommandLine} and every command it names is screened in
 * turn -- the ones an operator separates, the ones a substitution nests, and the one a
 * {@code sh -c} string carries. Each command's program is screened by {@link ProgramScreen} and
 * its redirections by {@link RedirectScreen}; its arguments are held to the
 * {@link ProtectedLocations} and the sandbox allowlist, and the whole line to the network rule and
 * the credential denylist. What those find is put to the person; only the sandbox allowlist
 * refuses outright.</p>
 *
 * <p>Thread-safe as far as the security settings it reads are: it holds no state of its own.</p>
 */
final class CommandLineScreen {

    private final SecurityConfig security;
    private final CredentialFiles              credentials;
    private final Predicate<String>            accessAllowed;
    private final ProgramScreen                programs;

    /**
     * @param security      the security settings, read on every screen
     * @param credentials   the credential files of the run
     * @param accessAllowed whether the run's file rules allow a path, which a redirect writes to
     */
    CommandLineScreen(SecurityConfig security, CredentialFiles credentials,
                      Predicate<String> accessAllowed) {
        this.security      = security;
        this.credentials   = credentials;
        this.accessAllowed = accessAllowed;
        this.programs      = new ProgramScreen(this::screen);
    }

    /**
     * Screens a whole command line.
     *
     * @param command the command line to screen
     * @return the verdict, with its reason
     */
    CommandScreening screen(String command) {
        if (command == null || command.trim().isEmpty()) {
            return CommandScreening.refused("no command was given");
        }
        ShellCommandLine line = ShellCommandLine.parse(command);
        if (line.segments().isEmpty()) {
            return CommandScreening.refused("the line names no program to run");
        }
        CommandScreening verdict = screenEverySegment(line, doubtAboutTheWholeLine(command));
        if (!verdict.allowed()) {
            return verdict;
        }
        if (line.isBackground()) {
            // Nothing that waits on this command can see a backgrounded child finish, stop it, or
            // collect what it printed -- so the timeout and the interrupt both stop applying.
            return CommandScreening.unclear("it puts a command into the background with '&'");
        }
        return CommandScreening.ok();
    }

    /**
     * Screens each command of the line, the nested ones included.
     *
     * <p>What the person has to settle does not end the reading: a later command that sandbox mode
     * forbids still refuses the whole line. Nor does a command this cannot read: {@code ./build.sh
     * && rm -rf work} has to be put to the person for its rm, not handed to the safety check as a
     * question about a script.</p>
     *
     * @param line       the parsed line
     * @param doubtSoFar what the line as a whole already raised
     * @return the first refusal, or the doubts combined
     */
    private CommandScreening screenEverySegment(ShellCommandLine line, CommandScreening doubtSoFar) {
        CommandScreening doubt = doubtSoFar;
        for (ShellCommandLine.Segment segment : line.allSegments()) {
            CommandScreening verdict = screenSegment(segment);
            if (isRefusal(verdict)) {
                return verdict;
            }
            doubt = firstDoubt(doubt, verdict);
        }
        return doubt;
    }

    /**
     * What the line as a whole raises for the person: reaching the network, naming a credential.
     *
     * @param command the whole command line
     * @return the doubt, or ok
     */
    private CommandScreening doubtAboutTheWholeLine(String command) {
        CommandScreening doubt = CommandScreening.ok();
        if (!security.isAllowRemoteExecution()
            && NetworkCommands.isReferencedBy(command)) {
            doubt = CommandScreening.forThePerson(
                    "it reaches the network, and security.allowRemoteExecution is off");
        }
        if (CredentialReferences.inCommand(command, credentials)) {
            // The path is left out on purpose: naming it would print the location of a secret into
            // the transcript, the session log and the model's next prompt.
            doubt = firstDoubt(doubt, CommandScreening.forThePerson(
                    "it names a protected credential file. `read` shows a .env file with its values "
                    + "hidden"));
        }
        return doubt;
    }

    /**
     * Screens one command of a line: its program, its arguments and its redirections.
     *
     * @param segment the command to screen
     * @return the verdict for this command alone
     */
    private CommandScreening screenSegment(ShellCommandLine.Segment segment) {
        CommandScreening redirected = RedirectScreen.screen(segment, accessAllowed);
        if (isRefusal(redirected) || segment.isEmpty()) {
            return redirected;
        }
        CommandScreening program = programs.screen(segment);
        if (isRefusal(program)) {
            return program;
        }
        CommandScreening arguments = screenArguments(segment.tokens());
        if (isRefusal(arguments)) {
            return arguments;
        }
        return firstDoubt(firstDoubt(redirected, program), arguments);
    }

    /**
     * Screens a command's arguments against the protected locations and the sandbox allowlist.
     *
     * @param tokens the command's words, at least one
     * @return for the person, refused by sandbox mode, or ok
     */
    private CommandScreening screenArguments(List<String> tokens) {
        // In sandbox mode, only allow whitelisted programs. The allowlist is matched against the
        // program as written: it is an opt-in "only these invocations" mode, so nothing it would
        // refuse becomes allowed here. Checked first, because it refuses outright and a question
        // for the person about the same line would be a question whose yes changes nothing.
        if (security.isSandboxMode()) {
            String program = tokens.get(0).toLowerCase();
            if (!SecurityValidator.sandboxAllows(security, program)) {
                return CommandScreening.refused(
                        "sandbox mode is on and '" + program + "' is not on security.allowedCommands");
            }
        }

        // Hold arguments that point into protected system locations, using the same check the file
        // commands apply, so "cat /etc/shadow" is put to the person for the shell exactly as
        // "read /etc/shadow" is.
        for (String token : tokens) {
            if (ProtectedLocations.isProtectedArgument(token)) {
                return CommandScreening.forThePerson(
                        "'" + token + "' points into a protected system location");
            }
        }
        return CommandScreening.ok();
    }
}
