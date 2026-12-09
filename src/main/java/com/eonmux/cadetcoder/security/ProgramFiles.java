package com.eonmux.cadetcoder.security;

import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The scripts a command line runs, when the line has a shape whose scripts are certain.
 *
 * <h2>Why</h2>
 *
 * <p>The screen reads the line and nothing else. For {@code python3 tool.py}, what the command does
 * is written in {@code tool.py}, and a judgement from the line alone can only guess. Whoever judges
 * the line can read the scripts instead.</p>
 *
 * <h2>Why only these shapes</h2>
 *
 * <p>A script is shown as what will run, so it must be what runs. A shell line can change a file
 * before it runs it, run it from another directory, or run something else under the same name, in
 * more ways than a reader of the line can follow: {@code git checkout}, a brace expansion, a
 * {@code >&} redirection, a {@code cd} that fails, a program found first on {@code PATH}. So the
 * scripts are named only for a line of this shape, and for any other line nothing is named:</p>
 *
 * <pre>
 * [cd DIR &amp;&amp;] STEP [| READER ...] [OPERATOR STEP [| READER ...] ...] [;]
 * </pre>
 *
 * <ul>
 *   <li>{@code OPERATOR} is {@code &amp;&amp;}, {@code ||} or {@code ;}.</li>
 *   <li>A {@code STEP} is one of three things. It runs a script: {@code PROGRAM [options] SCRIPT
 *       [arguments]}, after any variable assignments that leave what runs alone. It checks a
 *       script's syntax and runs none of it, as {@code bash -n SCRIPT} does. Or it is an
 *       {@code echo}, which changes nothing but the files it is redirected into.</li>
 *   <li>{@code PROGRAM} is {@code python}, {@code node}, {@code ruby} or {@code perl} and
 *       {@code SCRIPT} has one of its extensions, as in {@code python3 tool.py}; or a shell and any
 *       file, as in {@code bash build}; or the script is the program, run by its path, as in
 *       {@code ./build.sh}. Interpreters that load code named in a configuration file, such as
 *       {@code bun} with its {@code preload}, are not on the list.</li>
 *   <li>{@code DIR} is absolute or starts with {@code ./}, so {@code CDPATH} does not apply, and it
 *       is an existing directory, so the {@code cd} succeeds before {@code &amp;&amp;} runs the
 *       rest.</li>
 *   <li>{@code READER} is {@code head}, {@code tail}, {@code grep}, {@code wc} or {@code cat}, none
 *       of which writes a file.</li>
 *   <li>Outside quotes the line holds no pattern, brace, substitution, {@code ~}, {@code <},
 *       parenthesis, {@code #} or {@code !}, and no {@code &amp;} but in {@code &amp;&amp;} and in
 *       a redirection between numbered streams such as {@code 2>&amp;1}. Outside single quotes
 *       it holds no backslash or backtick. It holds no line break and no NUL anywhere, and no
 *       other control character outside quotes. The only expansions are a variable's value,
 *       as in {@code $HOME}, {@code ${NAME}} or {@code ${PIPESTATUS[0]}}, and a special parameter
 *       such as {@code $?}. None of them names a program, an option before a script, a script, a
 *       directory or a redirection.</li>
 *   <li>Every script, directory and redirection names a path with no {@code ..} step.</li>
 *   <li>Each option before a script is on the program's short list of options that take no
 *       value, load no other code and change no directory, such as {@code python3 -u} and
 *       {@code bash -euo pipefail}. Any other option, such as {@code python3 -c} or
 *       {@code node -r}, names nothing.</li>
 *   <li>Every redirection writes, and none writes into any of the line's scripts, under any
 *       name.</li>
 *   <li>{@code PATH} holds only absolute directories, so a program in the project cannot stand in
 *       for the one its name says.</li>
 * </ul>
 *
 * <p>One script can change another before it runs. Both are shown, so that change is in what the
 * reviewer reads.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
public final class ProgramFiles {

    /** The operators that may join two steps. */
    private static final Set<String> BETWEEN_STEPS = Set.of("&&", "||", ";");

    private ProgramFiles() {
    }

    /**
     * The scripts a command line runs, when its shape makes them certain.
     *
     * @param command          the command line
     * @param workingDirectory the directory the command runs in
     * @return the scripts, absolute and normalized, in the order the line runs them; empty for
     *         any other line
     */
    public static List<Path> scriptsOf(String command, Path workingDirectory) {
        return scriptsOf(command, workingDirectory, System.getenv("PATH"));
    }

    /**
     * {@link #scriptsOf(String, Path)} with the search path given.
     *
     * @param command          the command line
     * @param workingDirectory the directory the command runs in
     * @param searchPath       the {@code PATH} the command runs with
     * @return the scripts, absolute and normalized; empty for any other line
     */
    static List<Path> scriptsOf(String command, Path workingDirectory, String searchPath) {
        try {
            return find(command, workingDirectory, searchPath);
        } catch (InvalidPathException | SecurityException unreadable) {
            return List.of();
        }
    }

    private static List<Path> find(String command, Path workingDirectory, String searchPath) {
        if (command == null || workingDirectory == null || !onlyAbsolute(searchPath)
            || !FollowedLine.isFollowed(command)) {
            return List.of();
        }
        ShellCommandLine line = ShellCommandLine.parse(command);
        if (!isPlainSequence(line)) {
            return List.of();
        }
        Path    start   = workingDirectory.toAbsolutePath().normalize();
        boolean cdFirst = LeadingCd.startsWithCd(line);
        Path    here    = cdFirst ? LeadingCd.directoryAfter(line, start) : start;
        int     first   = cdFirst ? 1 : 0;
        if (here == null || first >= line.segments().size()) {
            return List.of();
        }
        return scriptsFrom(line, first, here);
    }

    /** Whether a line is a run of commands with nothing in front, behind or inside them. */
    private static boolean isPlainSequence(ShellCommandLine line) {
        List<ShellCommandLine.Segment> segments = line.segments();
        return !segments.isEmpty() && !line.startsWithOperator() && !line.isBackground()
               && segments.stream().allMatch(segment -> segment.substitutions().isEmpty());
    }

    /**
     * The scripts the steps from {@code first} on run.
     *
     * @param line  the parsed line
     * @param first the index of the first step
     * @param here  the directory the steps run in
     * @return the scripts, without repeats; empty when a step is not of the one shape
     */
    private static List<Path> scriptsFrom(ShellCommandLine line, int first, Path here) {
        List<ShellCommandLine.Segment>  segments  = line.segments();
        List<Path>                      scripts   = new ArrayList<>();
        List<ShellCommandLine.Redirect> redirects = new ArrayList<>();
        int                             at        = first;
        while (at < segments.size()) {
            ShellCommandLine.Segment step = segments.get(at);
            if (!ScriptStep.isEcho(step) && !ScriptStep.checksSyntax(step)) {
                Path script = ScriptStep.scriptRunBy(step, here);
                if (script == null) {
                    return List.of();
                }
                scripts.add(script);
            }
            redirects.addAll(step.redirects());
            at = nextStep(line, at);
            if (at < 0) {
                return List.of();
            }
        }
        return ScriptWrites.spareTheScripts(redirects, scripts, here)
               ? scripts.stream().distinct().toList()
               : List.of();
    }

    /**
     * Where the step after {@code step} starts, past the readers its output is piped into.
     *
     * @param line the parsed line
     * @param step the index of a step
     * @return the index of the next step, the number of segments after the last, or {@code -1}
     *         when the operators between them are not ones this follows
     */
    private static int nextStep(ShellCommandLine line, int step) {
        List<ShellCommandLine.Segment> segments = line.segments();
        int                            at       = step + 1;
        String                         operator = line.operatorAfter(step);
        while ("|".equals(operator)) {
            if (at >= segments.size() || !ScriptStep.isReader(segments.get(at))) {
                return -1;
            }
            operator = line.operatorAfter(at);
            at++;
        }
        boolean joined = at < segments.size() ? BETWEEN_STEPS.contains(operator)
                                              : operator.isEmpty() || ";".equals(operator);
        return joined ? at : -1;
    }

    /** Whether each directory on the search path is absolute. */
    private static boolean onlyAbsolute(String searchPath) {
        if (searchPath == null) {
            return true;
        }
        for (String entry : searchPath.split(Pattern.quote(File.pathSeparator), -1)) {
            if (entry.isEmpty() || !Paths.get(entry).isAbsolute()) {
                return false;
            }
        }
        return true;
    }
}
