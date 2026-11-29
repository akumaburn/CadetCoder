package com.eonmux.cadetcoder.security;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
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
 */
public final class ProgramFiles {

    /**
     * What one interpreter accepts before its script.
     *
     * @param extensions the endings its scripts have; empty for a shell, which runs any file
     * @param options    the options allowed before the script, none of which takes a value, loads
     *                   other code or changes the directory
     */
    private record Interpreter(Set<String> extensions, Set<String> options) {
    }

    private static final Map<Pattern, Interpreter> INTERPRETERS = Map.of(
            Pattern.compile("python[0-9.]*"), new Interpreter(
                    Set.of(".py"), Set.of("-u", "-B", "-O", "-OO", "-I", "-E", "-s", "-S", "-q")),
            Pattern.compile("node|nodejs"), new Interpreter(
                    Set.of(".js", ".mjs", ".cjs"),
                    Set.of("--no-warnings", "--enable-source-maps", "--trace-warnings")),
            Pattern.compile("ruby"), new Interpreter(Set.of(".rb"), Set.of("-w", "-W0", "-d")),
            Pattern.compile("perl"), new Interpreter(Set.of(".pl"), Set.of("-w", "-W", "-X", "-T")),
            Pattern.compile("sh|bash|zsh|dash|ksh"), new Interpreter(Set.of(), Set.of()));

    /** Short options a shell may take before its script, alone or together, as in {@code -eu}. */
    private static final Pattern SHELL_OPTIONS = Pattern.compile("-[euxv]+");

    /** Short options that end in {@code o}, whose value is the next word, as in {@code -euo}. */
    private static final Pattern SHELL_OPTIONS_WITH_O = Pattern.compile("-[euxv]*o");

    /** The values a shell's {@code -o} may take before its script. */
    private static final Set<String> SHELL_O_VALUES = Set.of("pipefail", "errexit", "nounset", "xtrace");

    /** Options of a shell that only checks a script, as in {@code bash -n} and {@code sh -nv}. */
    private static final Pattern SYNTAX_CHECK_OPTIONS = Pattern.compile("-[nvxeu]+");

    /** Programs a script's output may be piped into. None of them writes a file. */
    private static final Set<String> READERS = Set.of("head", "tail", "grep", "wc", "cat");

    /** The operators that may join two steps. */
    private static final Set<String> BETWEEN_STEPS = Set.of("&&", "||", ";");

    /** Characters that, outside quotes, make the shell read a line in a way this does not follow. */
    private static final String UNFOLLOWED_UNQUOTED = "{}*?[]~<()#";

    /** A variable's name. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /** The expansions of a variable this follows: {@code ${NAME}} and {@code ${NAME[0]}}. */
    private static final Pattern BRACED = Pattern.compile("\\$\\{[A-Za-z_][A-Za-z0-9_]*(\\[[0-9]+])?}");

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
        } catch (RuntimeException unreadable) {
            return List.of();
        }
    }

    private static List<Path> find(String command, Path workingDirectory, String searchPath) {
        if (command == null || workingDirectory == null || !onlyAbsolute(searchPath)
            || !followed(command)) {
            return List.of();
        }
        ShellCommandLine               line     = ShellCommandLine.parse(command);
        List<ShellCommandLine.Segment> segments = line.segments();
        if (segments.isEmpty() || line.startsWithOperator() || line.isBackground()
            || segments.stream().anyMatch(segment -> !segment.substitutions().isEmpty())) {
            return List.of();
        }
        Path here = workingDirectory.toAbsolutePath().normalize();
        int  at   = 0;
        if (isCd(segments.get(0))) {
            here = "&&".equals(line.operatorAfter(0)) ? afterCd(segments.get(0), here) : null;
            if (here == null) {
                return List.of();
            }
            at = 1;
        }
        if (at >= segments.size()) {
            return List.of();
        }
        List<Path>                      scripts   = new ArrayList<>();
        List<ShellCommandLine.Redirect> redirects = new ArrayList<>();
        while (at < segments.size()) {
            ShellCommandLine.Segment step = segments.get(at);
            if (!isEcho(step) && !checksSyntax(step)) {
                Path script = scriptRunBy(step, here);
                if (script == null) {
                    return List.of();
                }
                scripts.add(script);
            }
            redirects.addAll(step.redirects());
            String operator = line.operatorAfter(at++);
            while ("|".equals(operator)) {
                if (at >= segments.size() || !isReader(segments.get(at))) {
                    return List.of();
                }
                operator = line.operatorAfter(at++);
            }
            boolean more = at < segments.size();
            if (more ? !BETWEEN_STEPS.contains(operator)
                     : !operator.isEmpty() && !";".equals(operator)) {
                return List.of();
            }
        }
        for (ShellCommandLine.Redirect redirect : redirects) {
            if (!redirect.writes() || redirect.target().contains("$")) {
                return List.of();
            }
            for (Path script : scripts) {
                if (writesInto(redirect.target(), here, script)) {
                    return List.of();
                }
            }
        }
        return scripts.stream().distinct().toList();
    }

    /**
     * Whether the shell reads the line only in ways this follows.
     *
     * <p>Quote-aware, because what a character does depends on whether it is quoted: a {@code |}
     * inside {@code grep -E "a|b"} is text, and {@code ${PIPESTATUS[0]}} inside double quotes is
     * a variable, not a pattern.</p>
     */
    static boolean followed(String line) {
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\r' || c == '\n' || c == 0
                || (quote == 0 && Character.isISOControl(c))) {
                return false;
            }
            if (quote == '\'') {
                // Nothing is special inside single quotes, as in grep -E '\.sh$'.
                quote = c == '\'' ? 0 : quote;
                continue;
            }
            if (c == '\\' || c == '`') {
                return false;
            }
            if (c == '$') {
                int end = expansionEnd(line, i);
                if (end < 0) {
                    return false;
                }
                i = end - 1;
                continue;
            }
            if (c == '!') {
                return false;
            }
            if (quote == '"') {
                quote = c == '"' ? 0 : quote;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
            } else if (UNFOLLOWED_UNQUOTED.indexOf(c) >= 0) {
                return false;
            } else if (c == ';' && i + 1 < line.length() && line.charAt(i + 1) == ';') {
                return false;
            } else if (c == '&') {
                if (i + 1 >= line.length() || line.charAt(i + 1) != '&') {
                    return false;
                }
                i++;
            } else if (c == '|' && i + 1 < line.length() && line.charAt(i + 1) == '&') {
                return false;
            } else if (c == '>') {
                int after = redirectionEnd(line, i);
                if (after < 0) {
                    return false;
                }
                i = after - 1;
            }
        }
        return quote == 0;
    }

    /**
     * Where a {@code >} or {@code >>} ends, or {@code -1} for one this does not follow.
     *
     * <p>{@code >|} replaces a file that {@code noclobber} protects, and {@code >&WORD} sends both
     * streams to a file the parser does not see as one. The one {@code >&} followed is a
     * redirection between numbered streams, such as {@code 2>&1}.</p>
     */
    private static int redirectionEnd(String line, int at) {
        int next = at + 1;
        if (next < line.length() && line.charAt(next) == '>') {
            next++;
        }
        if (next < line.length() && line.charAt(next) == '|') {
            return -1;
        }
        if (next >= line.length() || line.charAt(next) != '&') {
            return next;
        }
        boolean descriptorBefore = at > 0 && Character.isDigit(line.charAt(at - 1));
        boolean longDescriptor   = at > 1 && descriptorBefore && Character.isDigit(line.charAt(at - 2));
        int     digit            = next + 1;
        boolean oneDigitAfter    = digit < line.length() && Character.isDigit(line.charAt(digit))
                                   && (digit + 1 >= line.length()
                                       || !Character.isDigit(line.charAt(digit + 1)));
        return oneDigitAfter && !longDescriptor ? digit + 1 : -1;
    }

    /**
     * Where an expansion that starts at {@code $} ends, or {@code -1} for one this does not
     * follow, such as {@code $(...)}, {@code $((...))} or {@code ${NAME:-...}}.
     */
    private static int expansionEnd(String line, int at) {
        if (at + 1 >= line.length()) {
            return -1;
        }
        char next = line.charAt(at + 1);
        if ("?#@*$!-".indexOf(next) >= 0 || Character.isDigit(next)) {
            return at + 2;
        }
        Matcher braced = BRACED.matcher(line).region(at, line.length());
        if (braced.lookingAt()) {
            return braced.end();
        }
        Matcher name = NAME.matcher(line).region(at + 1, line.length());
        return name.lookingAt() ? name.end() : -1;
    }

    /** Whether a step is an {@code echo}, which runs nothing. */
    private static boolean isEcho(ShellCommandLine.Segment step) {
        return !step.isEmpty() && "echo".equals(step.tokens().get(0)) && !step.isHidden(0);
    }

    /** Whether a step checks a script's syntax and runs none of it, as {@code bash -n x.sh}. */
    private static boolean checksSyntax(ShellCommandLine.Segment step) {
        List<String> tokens = step.tokens();
        if (tokens.size() < 3 || step.isHidden(0)) {
            return false;
        }
        Interpreter shell = interpreter(tokens.get(0));
        if (shell == null || !shell.extensions().isEmpty()) {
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
    private static boolean isReader(ShellCommandLine.Segment reader) {
        return !reader.isEmpty() && READERS.contains(reader.tokens().get(0)) && !reader.isHidden(0)
               && reader.redirects().isEmpty();
    }

    private static boolean isCd(ShellCommandLine.Segment segment) {
        return !segment.isEmpty() && "cd".equals(segment.tokens().get(0));
    }

    /**
     * Variables that change which code runs, rather than what the script is told.
     *
     * <p>{@code RESET_CHECK_ONLY=true bash reset.sh} still runs {@code reset.sh}, and the check
     * used to name no script for it, so the reviewer refused the line for not being shown the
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

    /** The script one command runs, or {@code null} when the command is not of the one shape. */
    private static Path scriptRunBy(ShellCommandLine.Segment segment, Path here) {
        List<String> all  = segment.tokens();
        int          skip = harmlessAssignments(all);
        if (skip < 0) {
            return null;
        }
        List<String> tokens = all.subList(skip, all.size());
        if (tokens.isEmpty() || segment.isHidden(skip)) {
            return null;
        }
        String program = tokens.get(0);
        if (program.contains("/")) {
            return program.startsWith("/") || program.startsWith("./") ? file(program, here) : null;
        }
        Interpreter spec = interpreter(program);
        if (spec == null) {
            return null;
        }
        int at = spec.extensions().isEmpty() ? shellScriptIndex(tokens) : scriptIndex(tokens, spec);
        if (at < 0) {
            return null;
        }
        for (int i = skip; i <= skip + at; i++) {
            if (segment.isHidden(i)) {
                return null;
            }
        }
        String name = tokens.get(at).toLowerCase(Locale.ROOT);
        if (!spec.extensions().isEmpty() && spec.extensions().stream().noneMatch(name::endsWith)) {
            return null;
        }
        return file(tokens.get(at), here);
    }

    private static Interpreter interpreter(String program) {
        String name = program.toLowerCase(Locale.ROOT);
        for (Map.Entry<Pattern, Interpreter> entry : INTERPRETERS.entrySet()) {
            if (entry.getKey().matcher(name).matches()) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** Where an interpreter's script is named, or {@code -1} when an option is not on its list. */
    private static int scriptIndex(List<String> tokens, Interpreter spec) {
        for (int i = 1; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (!token.startsWith("-") && !token.startsWith("+")) {
                return i;
            }
            if (!spec.options().contains(token)) {
                return -1;
            }
        }
        return -1;
    }

    /** Where a shell's script is named, or {@code -1} when an option is not on its list. */
    private static int shellScriptIndex(List<String> tokens) {
        for (int i = 1; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (!token.startsWith("-") && !token.startsWith("+")) {
                return i;
            }
            if (SHELL_OPTIONS_WITH_O.matcher(token).matches()) {
                if (i + 1 >= tokens.size() || !SHELL_O_VALUES.contains(tokens.get(i + 1))) {
                    return -1;
                }
                i++;
            } else if (!SHELL_OPTIONS.matcher(token).matches()) {
                return -1;
            }
        }
        return -1;
    }

    /** The regular file a plain path names, or {@code null}. */
    private static Path file(String name, Path here) {
        Path path = plain(name, here);
        return path != null && Files.isRegularFile(path) ? path : null;
    }

    /** A path with no {@code ..} step, resolved from {@code here}, or {@code null}. */
    private static Path plain(String name, Path here) {
        if (name.isEmpty() || name.startsWith("-")) {
            return null;
        }
        Path given = Paths.get(name);
        for (Path step : given) {
            if (step.toString().equals("..")) {
                return null;
            }
        }
        return (given.isAbsolute() ? given : here.resolve(given)).toAbsolutePath().normalize();
    }

    /** The directory {@code cd DIR} moves to, when it certainly succeeds; otherwise {@code null}. */
    private static Path afterCd(ShellCommandLine.Segment segment, Path from) {
        List<String> tokens = segment.tokens();
        if (tokens.size() != 2 || !tokens.get(0).equals("cd") || !segment.redirects().isEmpty()
            || segment.isHidden(1)) {
            return null;
        }
        String target = tokens.get(1);
        if (!target.startsWith("/") && !target.startsWith("./")) {
            return null; // bash searches CDPATH first
        }
        Path directory = plain(target, from);
        return directory != null && Files.isDirectory(directory) ? directory : null;
    }

    /** Whether a redirection writes into the script, through any link on the way. */
    private static boolean writesInto(String target, Path here, Path script) {
        Path path = plain(target, here);
        if (path == null || path.equals(script)) {
            return true;
        }
        try {
            // The same file under another name, through a link or a hard link, or in another case
            // on a file system that ignores case, is still the script.
            return Files.exists(path) && Files.isSameFile(path, script);
        } catch (IOException | RuntimeException unresolved) {
            return true;
        }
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
