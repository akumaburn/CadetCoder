package com.eonmux.cadetcoder.ai.parsing;

import java.util.Locale;

/**
 * The {@code COMMAND:} line of an ACTION block: the command it names and whatever it carried past
 * the command.
 *
 * <h2>Why the line is not the name</h2>
 *
 * <p>The catalogue teaches {@code job start}, {@code job output} and {@code job wait} as the names
 * of things to do, and every example of them is two words -- so with the whole line looked up as a
 * command, a model writing {@code COMMAND: job start} names a command that does not exist, the
 * block is refused as a format error, and after two retries the run ends. No command has a space in
 * its name, so the first word is the command and what follows it is an argument that was written a
 * line early.</p>
 *
 * <p>Only the verb is lower-cased. The rest keeps the case it was written in, because it is as
 * likely to be {@code README.md} as {@code start}.</p>
 *
 * @param verb    the command name, lower-cased
 * @param carried what the line held after the verb, trimmed; empty when it held only the verb
 */
record VerbLine(String verb, String carried) {

    /**
     * Reads a {@code COMMAND:} field.
     *
     * @param commandLine the field as it was written
     * @return its verb and what it carried
     */
    static VerbLine of(String commandLine) {
        String line  = commandLine.trim();
        int    space = firstSpaceIn(line);
        if (space < 0) {
            return new VerbLine(line.toLowerCase(Locale.ROOT), "");
        }
        return new VerbLine(line.substring(0, space).toLowerCase(Locale.ROOT),
                            line.substring(space + 1).trim());
    }

    /**
     * The arguments, with anything this line carried past the verb put in front of them.
     *
     * <h2>Why words the arguments already begin with are not added again</h2>
     *
     * <p>A model wrote {@code COMMAND: job start} and then, under it, the several-line form that
     * begins with {@code start}. Joined, the arguments began {@code start start}, and the second
     * {@code start} was run as a job of its own. What the verb line carries is an argument written a
     * line early; when the arguments repeat it, it was written twice, not meant twice.</p>
     *
     * @param argsStr the ARGS payload
     * @return the payload to read, which is the ARGS payload when the line held only the verb or the
     *         payload already begins with what it carried
     */
    String argumentsWith(String argsStr) {
        if (carried.isEmpty()) {
            return argsStr;
        }
        if (argsStr.isEmpty()) {
            return carried;
        }
        boolean repeated = argsStr.startsWith(carried)
                           && (argsStr.length() == carried.length()
                               || Character.isWhitespace(argsStr.charAt(carried.length())));
        return repeated ? argsStr : carried + " " + argsStr;
    }

    /** @return where the first run of whitespace begins, or {@code -1} when there is none */
    private static int firstSpaceIn(String line) {
        for (int i = 0; i < line.length(); i++) {
            if (Character.isWhitespace(line.charAt(i))) {
                return i;
            }
        }
        return -1;
    }
}
