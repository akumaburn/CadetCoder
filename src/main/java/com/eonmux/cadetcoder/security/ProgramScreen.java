package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.security.SecurityValidator.CommandScreening;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Screens the program one command runs, walking past the runners that only decorate another
 * command ({@code env FOO=1 xargs ...}), so the program that actually runs is the one screened.
 *
 * <p>A program is put through the {@link DangerousCommands} list, applied to the BASENAME, so
 * {@code /bin/rm} and {@code env rm} are held just like {@code rm}. A shell or an evaluator that is
 * told to run a command line of its own has that line screened as a whole, by the screen this was
 * given.</p>
 *
 * <p>Thread-safe: it holds only the function it hands nested lines to.</p>
 */
final class ProgramScreen {

    /**
     * Commands that merely decorate ANOTHER command ({@code env FOO=1 rm -rf /},
     * {@code xargs rm}, {@code time rm}). The token that follows them is what actually
     * runs, so the denylist has to be re-applied to it instead of stopping at the wrapper.
     */
    private static final Set<String> COMMAND_PREFIX_RUNNERS = Set.of(
            "env", "sudo", "doas", "nohup", "xargs", "time", "timeout", "nice", "ionice",
            "stdbuf", "setsid", "command", "chroot", "unbuffer");

    /**
     * Options of a prefix runner that take a value of their own.
     *
     * <p>The walk past a wrapper skips its options, and an option whose value is a separate token
     * leaves that value where the program name is expected. {@code xargs -n 1 rm} stopped the walk
     * at {@code 1}, which names no program, so {@code rm} was never screened -- while
     * {@code xargs -n1 rm} was refused. One spelling of one command cannot be the difference.</p>
     */
    private static final Set<String> PREFIX_RUNNER_VALUE_FLAGS =
            Set.of("-u", "-g", "-p", "-C", "-n", "-P", "-I", "-i", "-o", "-e", "-d", "-s", "-L",
                   "-k", "--user", "--group", "--max-args", "--max-procs", "--replace",
                   "--delimiter", "--signal", "--kill-after", "--input", "--output", "--error");

    /**
     * Programs that run a command line of their own.
     *
     * <p>Screened by reading what they were told to run, because the wrapper says nothing: the
     * whole of {@code bash -c "rm -rf /"} is one token as far as the outer line is concerned.</p>
     */
    private static final Set<String> SHELL_RUNNERS =
            Set.of("sh", "bash", "zsh", "dash", "ksh", "fish");

    /** Builtins that run text as a command; the text is screened as the command line it becomes. */
    private static final Set<String> EVALUATORS = Set.of("eval", "source", ".");

    /** Shell options that hold {@code -n}, alone or with {@code -v}, {@code -x}, {@code -e} or {@code -u}. */
    private static final Pattern SYNTAX_CHECK_OPTIONS = Pattern.compile("-[vxeu]*n[nvxeu]*");

    private final Function<String, CommandScreening> nestedLine;

    /**
     * @param nestedLine screens a whole command line, for the one a shell or an evaluator runs
     */
    ProgramScreen(Function<String, CommandScreening> nestedLine) {
        this.nestedLine = nestedLine;
    }

    /**
     * Screens the program a command runs.
     *
     * @param segment a command with at least one token
     * @return for the person for a listed program, unclear for one this cannot read, otherwise ok
     */
    CommandScreening screen(ShellCommandLine.Segment segment) {
        List<String> tokens = segment.tokens();
        int          index  = 0;
        while (index < tokens.size()) {
            if (segment.isHidden(index)) {
                return CommandScreening.unclear(
                        "the program it runs is built by expansion, so it cannot be read from the "
                        + "line");
            }
            // A shell runs `FOO=1 rm -rf x` by setting FOO and then running rm, and so does this:
            // read as a program name, `FOO=1` is on no denylist and decorates nothing, so the walk
            // stopped there and rm was never looked at.
            if (isEnvironmentAssignment(tokens.get(index))) {
                index++;
                continue;
            }
            Optional<CommandScreening> verdict = screenAt(segment, index);
            if (verdict.isPresent()) {
                return verdict.get();
            }
            index = pastTheRunnersOptions(tokens, index + 1);
        }
        return CommandScreening.ok();
    }

    /**
     * The verdict on the program named at {@code index}, in the order the rules apply.
     *
     * @param segment the command
     * @param index   where in its tokens the program is named
     * @return the verdict, or empty when the program is a runner and the walk goes on past it
     */
    private Optional<CommandScreening> screenAt(ShellCommandLine.Segment segment, int index) {
        String candidate = DangerousCommands.baseName(segment.tokens().get(index));
        if (candidate.isEmpty()) {
            // Nothing left to identify (e.g. a bare "/"): stop rather than guess.
            return Optional.of(CommandScreening.ok());
        }
        Optional<CommandScreening> verdict = screenListed(candidate, segment.tokens().get(index))
                .or(() -> screenCommandRunner(segment, index, candidate));
        if (verdict.isPresent() || COMMAND_PREFIX_RUNNERS.contains(candidate)) {
            return verdict;
        }
        return Optional.of(CommandScreening.ok());
    }

    /**
     * The verdict on a program the lists name, or a script run by its path.
     *
     * @param candidate the program's lower-cased basename
     * @param token     the program as written
     * @return the verdict, or empty when no list names it
     */
    private static Optional<CommandScreening> screenListed(String candidate, String token) {
        if (DangerousCommands.isDangerous(candidate)) {
            return Optional.of(CommandScreening.forThePerson(
                    "'" + candidate + "' is on the list of programs whose harm CadetCoder "
                    + "cannot undo"));
        }
        if (DangerousCommands.isReviewed(candidate)) {
            return Optional.of(CommandScreening.unclear(DangerousCommands.whyReviewed(candidate)));
        }
        if (isScriptFile(candidate)) {
            return Optional.of(CommandScreening.unclear(
                    "'" + token + "' runs a script file, whose contents this check cannot read"));
        }
        return Optional.empty();
    }

    /**
     * The verdict on a program that runs what it is given: a push of {@code git}, the line a
     * shell is told to run, the text an evaluator evaluates.
     *
     * @return the verdict, or empty when the program is none of these
     */
    private Optional<CommandScreening> screenCommandRunner(ShellCommandLine.Segment segment,
                                                           int index, String candidate) {
        if (candidate.equals("git")) {
            String rewrite = GitPushes.whatItCanDiscard(segment, index);
            return Optional.of(rewrite == null ? CommandScreening.ok()
                                               : CommandScreening.forThePerson(rewrite));
        }
        if (SHELL_RUNNERS.contains(candidate)) {
            return Optional.of(screenNestedShell(segment, index));
        }
        if (EVALUATORS.contains(candidate)) {
            return Optional.of(screenEvaluated(segment, index));
        }
        return Optional.empty();
    }

    /**
     * Screens the command line a {@code sh -c} carries, which is the one that actually runs.
     *
     * @param segment the segment naming the shell
     * @param at      where in its tokens the shell itself is
     * @return the verdict for what the shell was told to run
     */
    private CommandScreening screenNestedShell(ShellCommandLine.Segment segment, int at) {
        List<String> tokens = segment.tokens();
        for (int i = at + 1; i < tokens.size(); i++) {
            if (carriesTheDashC(tokens.get(i))) {
                return screenDashC(segment, i);
            }
        }
        return screenShellOperand(tokens, at + 1);
    }

    /**
     * Screens what follows a shell's {@code -c}.
     *
     * @param segment the segment naming the shell
     * @param dashC   where in its tokens the {@code -c} option is
     * @return the verdict for the command line the shell runs
     */
    private CommandScreening screenDashC(ShellCommandLine.Segment segment, int dashC) {
        List<String> tokens = segment.tokens();
        if (dashC + 1 >= tokens.size()) {
            return CommandScreening.unclear("it starts a shell with nothing to run");
        }
        if (segment.isHidden(dashC + 1)) {
            return CommandScreening.unclear(
                    "the command it hands to a shell is built by expansion");
        }
        return nestedLine.apply(tokens.get(dashC + 1));
    }

    /**
     * Screens a shell given no {@code -c}: one that runs a file, checks one, or reads its commands
     * from elsewhere.
     *
     * @param tokens the segment's tokens
     * @param from   the index just after the shell's name
     * @return the verdict
     */
    private static CommandScreening screenShellOperand(List<String> tokens, int from) {
        int operand = from;
        while (operand < tokens.size() && tokens.get(operand).startsWith("-")) {
            operand++;
        }
        if (operand >= tokens.size()) {
            // A shell with nothing to run takes its commands from somewhere this line does not say:
            // `echo rm -rf x | bash` is the readable version, and the half that says what runs was
            // screened as an `echo`.
            return CommandScreening.unclear(
                    "it starts a shell that reads its commands from somewhere this check cannot see");
        }
        if (onlyChecksSyntax(tokens.subList(from, operand))) {
            // `bash -n deploy.sh` reads the file and runs none of it, which is how a script is
            // checked before it is run. Sent to review as a script it was the one command the
            // check could not tell apart from running the script, and each syntax check cost a
            // judgement and printed a warning first.
            return CommandScreening.ok();
        }
        return screenShellFile(tokens.get(operand));
    }

    /**
     * Screens a file a shell is invoked to run.
     *
     * <p>The file is judged as it would be judged if it were run directly, so how a script is
     * spelled is not what decides whether anybody is asked about it -- {@code bash deploy.sh} and
     * {@code ./deploy.sh} get the same answer. A file this check has no rule against is ordinary
     * work: its contents are no more readable than a Makefile's, and running one is what
     * {@code make} and {@code python} do too.</p>
     *
     * @param file the file as written
     * @return unclear for a script file, otherwise ok
     */
    private static CommandScreening screenShellFile(String file) {
        if (isScriptFile(DangerousCommands.baseName(file))) {
            return CommandScreening.unclear(
                    "'" + file + "' runs a script file, whose contents this check cannot read");
        }
        return CommandScreening.ok();
    }

    /**
     * Whether a shell's options before its script turn on {@code noexec} and nothing else.
     *
     * <p>Only {@code -n} with the options that print or tighten checking counts. An option such
     * as {@code -i} or {@code -l} changes how the shell starts, so a line that gives one, in the
     * same token or its own, is left to review.</p>
     *
     * @param options the option tokens given to the shell before its script
     * @return whether the shell reads its script without running any of it
     */
    private static boolean onlyChecksSyntax(List<String> options) {
        return !options.isEmpty()
               && options.stream().allMatch(option -> SYNTAX_CHECK_OPTIONS.matcher(option).matches());
    }

    /**
     * Whether a shell option token says the next token is a command line.
     *
     * <p>Short options combine, so {@code -lc}, {@code -ec} and {@code -cx} all mean {@code -c} and
     * none of them is the two characters {@code -c}. A check that compared for equality read
     * {@code bash -lc "rm -rf x"} as a shell with no command at all and allowed it outright.</p>
     *
     * @param token one token after the shell's name
     * @return whether the token after it is what the shell will run
     */
    private static boolean carriesTheDashC(String token) {
        if (token.length() < 2 || token.charAt(0) != '-' || token.startsWith("--")) {
            return false;
        }
        return token.indexOf('c', 1) >= 0 && token.indexOf('=') < 0;
    }

    /**
     * Screens what an {@code eval} is about to run.
     *
     * @param segment the segment naming the evaluator
     * @param at      where in its tokens the evaluator itself is
     * @return the verdict for the text being evaluated
     */
    private CommandScreening screenEvaluated(ShellCommandLine.Segment segment, int at) {
        List<String>  tokens    = segment.tokens();
        StringBuilder evaluated = new StringBuilder();
        for (int i = at + 1; i < tokens.size(); i++) {
            if (segment.isHidden(i)) {
                return CommandScreening.unclear(
                        "the text it evaluates is built by expansion, so it cannot be read from the "
                        + "line");
            }
            if (evaluated.length() > 0) {
                evaluated.append(' ');
            }
            evaluated.append(tokens.get(i));
        }
        if (evaluated.length() == 0) {
            return CommandScreening.ok();
        }
        return nestedLine.apply(evaluated.toString());
    }

    /** Whether a program token names a script or binary file run directly rather than a program. */
    private static boolean isScriptFile(String candidate) {
        return candidate.endsWith(".sh") || candidate.endsWith(".bat")
               || candidate.endsWith(".cmd") || candidate.endsWith(".exe");
    }

    /**
     * Walks past what a prefix runner was given, to where the program it runs is named.
     *
     * <p>Its options are skipped, and so is the value of an option that takes one as a separate
     * token. So is a bare number, which no program is called and every one of these runners takes
     * as an operand -- {@code timeout 60 rm -rf x} names the program two tokens along, and a walk
     * that stopped at {@code 60} screened nothing at all.</p>
     *
     * @param tokens the segment's tokens
     * @param from   the index just after the runner
     * @return where the program it runs should be named
     */
    private static int pastTheRunnersOptions(List<String> tokens, int from) {
        int index = from;
        while (index < tokens.size()) {
            String token = tokens.get(index);
            if (isEnvironmentAssignment(token)) {
                index++;
            } else if (token.startsWith("-")) {
                boolean takesAvalue = PREFIX_RUNNER_VALUE_FLAGS.contains(token);
                index++;
                if (takesAvalue && index < tokens.size()) {
                    index++;
                }
            } else if (isBareOperand(token)) {
                index++;
            } else {
                return index;
            }
        }
        return index;
    }

    /** Whether a token is a number, with or without a unit, and so names no program. */
    private static boolean isBareOperand(String token) {
        String value = token.endsWith("s") || token.endsWith("m") || token.endsWith("h")
                       || token.endsWith("d")
                       ? token.substring(0, token.length() - 1)
                       : token;
        if (value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i)) && value.charAt(i) != '.') {
                return false;
            }
        }
        return true;
    }

    /** Whether a token is a shell {@code NAME=VALUE} environment assignment (as accepted by {@code env}). */
    private static boolean isEnvironmentAssignment(String token) {
        int equals = token.indexOf('=');
        if (equals <= 0) {
            return false;
        }
        for (int i = 0; i < equals; i++) {
            char c = token.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_') {
                return false;
            }
        }
        return Character.isLetter(token.charAt(0)) || token.charAt(0) == '_';
    }
}
