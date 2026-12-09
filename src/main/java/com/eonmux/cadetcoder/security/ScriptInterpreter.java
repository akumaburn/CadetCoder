package com.eonmux.cadetcoder.security;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What one interpreter accepts before its script.
 *
 * <p>Immutable and thread-safe.</p>
 *
 * @param extensions the endings its scripts have; empty for a shell, which runs any file
 * @param options    the options allowed before the script, none of which takes a value, loads
 *                   other code or changes the directory
 */
record ScriptInterpreter(Set<String> extensions, Set<String> options) {

    private static final Map<Pattern, ScriptInterpreter> INTERPRETERS = Map.of(
            Pattern.compile("python[0-9.]*"), new ScriptInterpreter(
                    Set.of(".py"), Set.of("-u", "-B", "-O", "-OO", "-I", "-E", "-s", "-S", "-q")),
            Pattern.compile("node|nodejs"), new ScriptInterpreter(
                    Set.of(".js", ".mjs", ".cjs"),
                    Set.of("--no-warnings", "--enable-source-maps", "--trace-warnings")),
            Pattern.compile("ruby"), new ScriptInterpreter(Set.of(".rb"), Set.of("-w", "-W0", "-d")),
            Pattern.compile("perl"), new ScriptInterpreter(Set.of(".pl"), Set.of("-w", "-W", "-X", "-T")),
            Pattern.compile("sh|bash|zsh|dash|ksh"), new ScriptInterpreter(Set.of(), Set.of()));

    /** Short options a shell may take before its script, alone or together, as in {@code -eu}. */
    private static final Pattern SHELL_OPTIONS = Pattern.compile("-[euxv]+");

    /** Short options that end in {@code o}, whose value is the next word, as in {@code -euo}. */
    private static final Pattern SHELL_OPTIONS_WITH_O = Pattern.compile("-[euxv]*o");

    /** The values a shell's {@code -o} may take before its script. */
    private static final Set<String> SHELL_O_VALUES = Set.of("pipefail", "errexit", "nounset", "xtrace");

    /**
     * The interpreter a program name runs.
     *
     * @param program the program as written, without a directory
     * @return the interpreter, or {@code null} when the program is none this follows
     */
    static ScriptInterpreter named(String program) {
        String name = program.toLowerCase(Locale.ROOT);
        for (Map.Entry<Pattern, ScriptInterpreter> entry : INTERPRETERS.entrySet()) {
            if (entry.getKey().matcher(name).matches()) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** @return whether this is a shell, which runs a file of any name */
    boolean isShell() {
        return extensions.isEmpty();
    }

    /**
     * @param lowerName a script's name, lower-cased
     * @return whether this interpreter runs a script of that name
     */
    boolean runsScriptNamed(String lowerName) {
        return isShell() || extensions.stream().anyMatch(lowerName::endsWith);
    }

    /**
     * Where the script is named in a command that starts with this interpreter.
     *
     * @param tokens the command's words, the interpreter first
     * @return the script's index, or {@code -1} when an option is not on this interpreter's list
     */
    int scriptIndex(List<String> tokens) {
        return isShell() ? shellScriptIndex(tokens) : interpreterScriptIndex(tokens);
    }

    private int interpreterScriptIndex(List<String> tokens) {
        for (int i = 1; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (!token.startsWith("-") && !token.startsWith("+")) {
                return i;
            }
            if (!options.contains(token)) {
                return -1;
            }
        }
        return -1;
    }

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
}
