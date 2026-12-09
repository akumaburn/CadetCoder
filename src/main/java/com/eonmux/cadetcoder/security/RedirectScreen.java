package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.security.SecurityValidator.CommandScreening;

import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.function.Predicate;

/**
 * Screens the files a command redirects to or from.
 *
 * <p>Stateless and thread-safe.</p>
 */
final class RedirectScreen {

    private RedirectScreen() {
    }

    /**
     * Screens every redirection of one command.
     *
     * @param segment       the command whose redirections to screen
     * @param accessAllowed whether the run's file rules allow a path
     * @return the verdict
     */
    static CommandScreening screen(ShellCommandLine.Segment segment,
                                   Predicate<String> accessAllowed) {
        CommandScreening doubt = CommandScreening.ok();
        for (ShellCommandLine.Redirect redirect : segment.redirects()) {
            CommandScreening verdict = screenOne(redirect, accessAllowed);
            if (verdict.personOnly()) {
                return verdict;
            }
            doubt = ScreeningVerdicts.firstDoubt(doubt, verdict);
        }
        return doubt;
    }

    /**
     * Screens the file one redirection names.
     *
     * @param redirect      the redirection
     * @param accessAllowed whether the run's file rules allow a path
     * @return for the person when the file is held, unclear when it cannot be read, otherwise ok
     */
    private static CommandScreening screenOne(ShellCommandLine.Redirect redirect,
                                              Predicate<String> accessAllowed) {
        String target = redirect.target();
        if (target.isEmpty() || ProtectedLocations.isHarmlessDevice(target)) {
            return CommandScreening.ok();
        }
        if (target.indexOf('$') >= 0) {
            return CommandScreening.unclear(
                    "the file it redirects to is named by an expansion, so it cannot be read "
                    + "from the line");
        }
        String opened = asTheShellOpens(target);
        if (opened == null) {
            return CommandScreening.forThePerson(
                    "it redirects to '" + target + "', whose '~' form the check does not resolve");
        }
        if (ProtectedLocations.isProtectedArgument(opened)) {
            return CommandScreening.forThePerson(
                    "it redirects to '" + target + "', inside a protected system location");
        }
        if (redirect.writes() && !writeIsAllowedTo(opened, accessAllowed)) {
            return CommandScreening.forThePerson(
                    "it writes to '" + target + "', which the file policy does not allow");
        }
        return CommandScreening.ok();
    }

    /**
     * The file a redirect target names once the shell expands a leading {@code ~}.
     *
     * <p>Read as a plain path, {@code ~/.bashrc} is a folder called {@code ~} inside the project,
     * and the shell writes to the home directory instead.</p>
     *
     * @param target the target as written on the line
     * @return the path the shell opens, or {@code null} for any other {@code ~} form, such as
     *         {@code ~name} or {@code ~+}, which this does not resolve
     */
    private static String asTheShellOpens(String target) {
        if (!target.startsWith("~")) {
            return target;
        }
        String home = System.getProperty("user.home");
        if (home == null || !(target.equals("~") || target.startsWith("~/"))) {
            return null;
        }
        return home + target.substring(1);
    }

    /**
     * Whether a shell redirect may write where it says.
     *
     * <h2>Why the file commands' policy decides this</h2>
     *
     * <p>{@code write ~/.bashrc} is refused by {@link WritePathPolicy}, which allows the working
     * directory and the system temporary directory and nothing else, whatever
     * {@code security.allowOutsideProject} says. Screened by the looser file-access check alone,
     * {@code bash "echo ... &gt;&gt; ~/.bashrc"} would be allowed on the shipped defaults: one act
     * with two policies, and the weaker one reached through the tool that runs arbitrary
     * programs.</p>
     *
     * @param target        the file the redirect names
     * @param accessAllowed whether the run's file rules allow a path
     * @return whether writing there is within the policy every other writer follows
     */
    private static boolean writeIsAllowedTo(String target, Predicate<String> accessAllowed) {
        try {
            return WritePathPolicy.decide(Paths.get(target), accessAllowed)
                   == WritePathPolicy.Decision.ALLOWED;
        } catch (InvalidPathException unreadable) {
            // A path this cannot even parse is not one to allow a write to.
            return false;
        }
    }
}
