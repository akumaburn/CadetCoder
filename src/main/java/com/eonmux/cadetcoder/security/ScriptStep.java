package com.eonmux.cadetcoder.security;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What one step of a command line runs, for the shapes {@link ProgramFiles} names scripts for: a
 * script run by an interpreter or by its path, a shell's syntax check, an {@code echo}, and the
 * readers a step's output may be piped into.
 *
 * <p>Stateless and thread-safe.</p>
 */
final class ScriptStep {

    /** Options of a shell that only checks a script, as in {@code bash -n} and {@code sh -nv}. */
    private static final Pattern SYNTAX_CHECK_OPTIONS = Pattern.compile("-[nvxeu]+");

    /** Programs a script's output may be piped into. None of them writes a file. */
    private static final Set<String> READERS = Set.of("head", "tail", "grep", "wc", "cat");

    /**
     * Variables that change which code runs, rather than what the script is told.
     *
     * <p>{@code RESET_CHECK_ONLY=true bash reset.sh} still runs {@code reset.sh}, and a check
     * that names no script for it leaves the reviewer refusing the line for not being shown the
     * script. {@code BASH_ENV=other.sh bash reset.sh} runs {@code other.sh} first, and a
     * {@code PATH} or a preloaded library changes the programs the script calls, so a line that
     * sets one of these names no script.</p>
     *
     * <p>Each interpreter's own variables are matched by prefix, because its list grows:
     * {@code PYTHONWARNINGS} imports the module a warning category names.</p>
     */
    private static final Set<String> CHANGES_WHAT_RUNS = Set.of(
            "PATH", "ENV", "SHELLOPTS", "IFS", "PS4", "CDPATH", "GCONV_PATH", "GLIBC_TUNABLES");

    /** The prefixes of the loader's and each interpreter's own variables. */
    private static final List<String> CHANGES_WHAT_RUNS_PREFIXES = List.of(
            "LD_", "DYLD_", "BASH", "PYTHON", "NODE_", "NPM_", "PERL", "RUBY", "GEM_", "JAVA",
            "_JAVA", "JDK_");

    /** A shell variable assignment, as in {@code FOO=1}. */
    private static final Pattern ASSIGNMENT = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)=.*");

    private ScriptStep() {
    }

    /** Whether a step is an {@code echo}, which runs nothing. */
    static boolean isEcho(ShellCommandLine.Segment step) {
        return !step.isEmpty() && "echo".equals(step.tokens().get(0)) && !step.isHidden(0);
    }

    /** Whether a step checks a script's syntax and runs none of it, as {@code bash -n x.sh}. */
    static boolean checksSyntax(ShellCommandLine.Segment step) {
        List<String> tokens = step.tokens();
        if (tokens.size() < 3 || step.isHidden(0)) {
            return false;
        }
        ScriptInterpreter shell = ScriptInterpreter.named(tokens.get(0));
        if (shell == null || !shell.isShell()) {
            return false;
        }
        boolean checks = false;
        int     at     = 1;
        for (; at < tokens.size() && tokens.get(at).startsWith("-"); at++) {
            if (step.isHidden(at) || !SYNTAX_CHECK_OPTIONS.matcher(tokens.get(at)).matches()) {
                return false;
            }
            checks |= tokens.get(at).contains("n");
        }
        return checks && at < tokens.size() && !step.isHidden(at);
    }

    /** Whether a segment reads its input and writes no file. */
    static boolean isReader(ShellCommandLine.Segment reader) {
        return !reader.isEmpty() && READERS.contains(reader.tokens().get(0)) && !reader.isHidden(0)
               && reader.redirects().isEmpty();
    }

    /**
     * The script one command runs.
     *
     * @param segment the command
     * @param here    the directory it runs in
     * @return the script, or {@code null} when the command is not of the one shape
     */
    static Path scriptRunBy(ShellCommandLine.Segment segment, Path here) {
        List<String> all  = segment.tokens();
        int          skip = harmlessAssignments(all);
        if (skip < 0 || skip >= all.size() || segment.isHidden(skip)) {
            return null;
        }
        String program = all.get(skip);
        if (program.contains("/")) {
            return program.startsWith("/") || program.startsWith("./")
                   ? PlainPath.regularFile(program, here)
                   : null;
        }
        return interpretedScript(segment, skip, here);
    }

    /**
     * The script an interpreter named at {@code skip} is given.
     *
     * @return the script, or {@code null} when an option is not on the interpreter's list, a word
     *         up to the script is built by expansion, or the script lacks the interpreter's ending
     */
    private static Path interpretedScript(ShellCommandLine.Segment segment, int skip, Path here) {
        List<String>      tokens = segment.tokens().subList(skip, segment.tokens().size());
        ScriptInterpreter spec   = ScriptInterpreter.named(tokens.get(0));
        if (spec == null) {
            return null;
        }
        int at = spec.scriptIndex(tokens);
        if (at < 0 || isAnyHidden(segment, skip, skip + at)
            || !spec.runsScriptNamed(tokens.get(at).toLowerCase(Locale.ROOT))) {
            return null;
        }
        return PlainPath.regularFile(tokens.get(at), here);
    }

    /** Whether any token from {@code from} to {@code to}, both included, is built by expansion. */
    private static boolean isAnyHidden(ShellCommandLine.Segment segment, int from, int to) {
        for (int i = from; i <= to; i++) {
            if (segment.isHidden(i)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param tokens a command's words
     * @return how many leading words are assignments that leave what runs alone, or {@code -1}
     *         when one of them changes it
     */
    private static int harmlessAssignments(List<String> tokens) {
        int at = 0;
        while (at < tokens.size()) {
            Matcher assignment = ASSIGNMENT.matcher(tokens.get(at));
            if (!assignment.matches()) {
                break;
            }
            String name = assignment.group(1);
            if (CHANGES_WHAT_RUNS.contains(name)
                || CHANGES_WHAT_RUNS_PREFIXES.stream().anyMatch(name::startsWith)) {
                return -1;
            }
            at++;
        }
        return at;
    }
}
