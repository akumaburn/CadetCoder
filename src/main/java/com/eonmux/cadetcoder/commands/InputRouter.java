package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.CommandLineTokenizer;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Decides whether a line of input is a <em>command invocation</em> or a <em>natural-language message
 * for the AI</em>, and is the single source of truth for that decision across every entry point.
 *
 * <h2>Why this exists</h2>
 *
 * <p>Roughly twenty command names are also ordinary English sentence-openers ({@code read},
 * {@code write}, {@code edit}, {@code explain}, {@code commit}, {@code push}, {@code run},
 * {@code find}, {@code help}, ...). A router that dispatched the first whitespace-separated word
 * whenever it named a registered command would silently execute a plain request as a tool call
 * against the words of the sentence:</p>
 *
 * <pre>
 *   write a test for Foo   -&gt; WriteCommand argv ["a","test","for","Foo"]  -&gt; creates a file named "a"
 *   commit the changes     -&gt; CommitCommand                               -&gt; a real git commit
 *   push to origin         -&gt; PushCommand                                 -&gt; a real git push
 *   explain how auth works -&gt; ExplainCommand                              -&gt; "File not found: how"
 * </pre>
 *
 * <p>Meanwhile {@code what does this do?} would fall through to chat, so whether the user was
 * talking to a tool or to the model would depend on an invisible property of their first word.</p>
 *
 * <h2>The rule</h2>
 *
 * <p>A leading {@code /} means "this is a command" and nothing else does. {@code /read Foo.java} is
 * always the read command; {@code read Foo.java and summarize it} is always a message. A leading
 * {@code //} escapes, so a message may itself begin with a slash.</p>
 *
 * <p>{@link Mode#ARGV} relaxes exactly one thing for the non-interactive CLI: a bare first token that
 * names a registered command still dispatches, because {@code cadet read Foo.java} is the documented
 * command-line contract and scripts depend on it. There is no ambiguity to resolve on a real argv --
 * the shell has already tokenized it and the user typed the command name deliberately. In
 * {@link Mode#CONVERSATION} (the interactive shell, where the primary activity is talking to the
 * model) only the explicit {@code /} form is a command.</p>
 *
 * <p>The router never decides whether a command <em>exists</em> beyond reporting {@link Routed#isKnown()};
 * dispatch and error reporting stay with {@link com.eonmux.cadetcoder.commands.CommandRegistry}.</p>
 */
public final class InputRouter {

    /** The character that marks an explicit command invocation. */
    public static final char COMMAND_PREFIX = '/';

    private InputRouter() {
    }

    /** What a routed line turned out to be. */
    public enum Kind {
        /** Dispatch {@link Routed#getName()} with {@link Routed#getArgs()}. */
        COMMAND,
        /** Send {@link Routed#getText()} to the AI. */
        CHAT,
        /** The line was blank; do nothing. */
        EMPTY
    }

    /** How permissive the caller wants bare (unprefixed) input to be. */
    public enum Mode {
        /**
         * Non-interactive {@code cadet <args>} invocation: a bare first token naming a registered
         * command dispatches as that command. Preserves the existing command-line contract.
         */
        ARGV,
        /**
         * Interactive shell: only an explicit {@code /} prefix names a command; everything else is a
         * message for the AI.
         */
        CONVERSATION
    }

    /** An immutable routing decision. */
    public static final class Routed {

        private final Kind     kind;
        private final String   name;
        private final String[] args;
        private final String   text;
        private final boolean  explicit;
        private final boolean  known;
        private final String   shadowedCommand;

        /** An empty line, or a message for the AI. */
        private Routed(Kind kind, String text, String shadowedCommand) {
            this.kind            = kind;
            this.name            = null;
            this.args            = new String[0];
            this.text            = text;
            this.explicit        = false;
            this.known           = false;
            this.shadowedCommand = shadowedCommand;
        }

        /** A command invocation, written the way {@code invocation} says. */
        private Routed(String name, String[] args, Invocation invocation) {
            this.kind            = Kind.COMMAND;
            this.name            = name;
            this.args            = args.clone();
            this.text            = null;
            this.explicit        = invocation != Invocation.BARE_KNOWN;
            this.known           = invocation != Invocation.SLASHED_UNKNOWN;
            this.shadowedCommand = null;
        }

        /** A message for the AI, with the command its first word also names, if any. */
        private static Routed chat(String text, String shadowedCommand) {
            return new Routed(Kind.CHAT, text, shadowedCommand);
        }

        /** A command the user named with an explicit {@code /}, registered or not. */
        private static Routed slashedCommand(String name, String[] args, Set<String> known) {
            return new Routed(name, args, known.contains(name) ? Invocation.SLASHED_KNOWN
                                                               : Invocation.SLASHED_UNKNOWN);
        }

        /** A bare first token that names a registered command, which dispatches only in ARGV mode. */
        private static Routed bareCommand(String name, String[] args) {
            return new Routed(name, args, Invocation.BARE_KNOWN);
        }

        /** @return what the line turned out to be */
        public Kind getKind() {
            return kind;
        }

        /** @return the lower-cased command name, or {@code null} when this is not a command */
        public String getName() {
            return name;
        }

        /** @return a copy of the command arguments; empty when this is not a command */
        public String[] getArgs() {
            return args.clone();
        }

        /** @return the full message text, or {@code null} when this is not a chat message */
        public String getText() {
            return text;
        }

        /** @return {@code true} when the user wrote an explicit {@code /} prefix */
        public boolean isExplicit() {
            return explicit;
        }

        /** @return {@code true} when {@link #getName()} names a registered command */
        public boolean isKnown() {
            return known;
        }

        /**
         * For a chat message whose first word also names a registered command, that command name;
         * {@code null} otherwise. Callers use it to offer "did you mean {@code /write}?" without
         * having to re-tokenize the line.
         *
         * @return the shadowed command name, or {@code null}
         */
        public String getShadowedCommand() {
            return shadowedCommand;
        }

        /** @return {@code true} when the line is a command to dispatch */
        public boolean isCommand() {
            return kind == Kind.COMMAND;
        }

        /** @return {@code true} when the line is a message for the AI */
        public boolean isChat() {
            return kind == Kind.CHAT;
        }

        /** @return {@code true} when the line asks for nothing */
        public boolean isEmpty() {
            return kind == Kind.EMPTY;
        }
    }

    /** How a command came to be named, which settles both whether it was explicit and known. */
    private enum Invocation {
        /** Written as {@code /name}, and {@code name} is registered. */
        SLASHED_KNOWN,
        /** Written as {@code /name}, and nothing is registered under {@code name}. */
        SLASHED_UNKNOWN,
        /** Written as a bare registered name, which only {@link Mode#ARGV} dispatches. */
        BARE_KNOWN
    }

    private static final Routed EMPTY_RESULT = new Routed(Kind.EMPTY, null, null);

    /**
     * Routes a raw line of input.
     *
     * @param line           the line as typed (may be {@code null} or blank)
     * @param knownCommands  the registered command names, lower-cased; may be {@code null}/empty, in
     *                       which case nothing is considered "known" and bare input is always chat
     * @param mode           how permissive bare input should be
     * @return the routing decision, never {@code null}
     */
    public static Routed route(String line, Set<String> knownCommands, Mode mode) {
        String trimmed = line == null ? "" : line.trim();
        if (trimmed.isEmpty()) {
            return EMPTY_RESULT;
        }
        // "//..." escapes: the user wants a message that itself starts with a slash.
        if (trimmed.startsWith("//")) {
            return Routed.chat(trimmed.substring(1), null);
        }
        Set<String> known = normalizeKnown(knownCommands);
        if (trimmed.charAt(0) == COMMAND_PREFIX) {
            return routeSlashedLine(trimmed.substring(1).trim(), known);
        }
        return routeBareLine(trimmed, known, mode);
    }

    /**
     * Routes the part of a line after its leading {@code /}.
     *
     * @param body  that part, trimmed
     * @param known the registered command names, normalised
     * @return the command it names, or the empty result when it names nothing
     */
    private static Routed routeSlashedLine(String body, Set<String> known) {
        if (body.isEmpty()) {
            // A lone "/" is not a command name and not worth sending to the model.
            return EMPTY_RESULT;
        }
        String[] tokens = CommandLineTokenizer.tokenize(body);
        if (tokens.length == 0) {
            return EMPTY_RESULT;
        }
        return Routed.slashedCommand(normalizeName(tokens[0]), tail(tokens), known);
    }

    /**
     * Routes a trimmed line that does not start with a slash.
     *
     * @param trimmed the line, trimmed and not empty
     * @param known   the registered command names, normalised
     * @param mode    how permissive bare input should be
     * @return a bare command in {@link Mode#ARGV}, otherwise a message for the AI
     */
    private static Routed routeBareLine(String trimmed, Set<String> known, Mode mode) {
        String[] tokens = CommandLineTokenizer.tokenize(trimmed);
        if (tokens.length == 0) {
            return EMPTY_RESULT;
        }
        String first = normalizeName(tokens[0]);
        if (!known.contains(first)) {
            return Routed.chat(trimmed, null);
        }
        return mode == Mode.ARGV ? Routed.bareCommand(first, tail(tokens))
                                 : Routed.chat(trimmed, first);
    }

    /** Every token after the first. */
    private static String[] tail(String[] tokens) {
        return Arrays.copyOfRange(tokens, 1, tokens.length);
    }

    /**
     * Routes a line whose pasted markers have been put back to what they stand for.
     *
     * <h2>Why the decision is made on what was typed</h2>
     *
     * <p>A marker such as {@code [#1: image shot.png]} stands for the file's path, and the path is
     * absolute, so putting it back at the start of a line produces a leading slash that nobody
     * typed. That slash is the one thing this router treats as meaning "command", so dropping a
     * screenshot at an empty prompt and asking a question about it -- the whole point of dropping
     * one -- would be dispatched as a command named after the file:</p>
     *
     * <pre>
     *   [#1: image shot.png] transcribe this   typed
     *   /tmp/shot.png transcribe this          sent
     *   Unknown command: tmp/shot.png          reported
     * </pre>
     *
     * <p>The slash that names a command is one the person typed. So the decision is taken from the
     * line as typed, and the line with the markers put back is what the command or the model is
     * given. Only that decision moves: a line whose markers make no difference to it is routed
     * as the line with the markers put back, arguments and all.</p>
     *
     * @param typed         the line as the person typed it, markers and all
     * @param expanded      the same line with each marker put back to what it stands for
     * @param knownCommands the registered command names, lower-cased
     * @param mode          how permissive bare input should be
     * @return the routing decision, never {@code null}
     */
    public static Routed route(String typed, String expanded, Set<String> knownCommands, Mode mode) {
        Routed asSent = route(expanded, knownCommands, mode);
        if (typed == null || typed.equals(expanded) || !asSent.isCommand()) {
            return asSent;
        }
        Routed asTyped = route(typed, knownCommands, mode);
        if (asTyped.isCommand()) {
            // The person named the command. What the markers stand for are its arguments, and those
            // are read from the line that carries them.
            return asSent;
        }
        return Routed.chat(expanded.trim(), asTyped.getShadowedCommand());
    }

    /**
     * Routes an already-tokenized argument vector, as handed to {@code main}. The tokens are joined
     * with single spaces to reconstruct the line, which is lossless for routing purposes: the shell
     * has already resolved quoting, and only the FIRST token decides command-vs-chat.
     *
     * <p>Argument tokens are taken from {@code argv} directly rather than re-tokenized, so a single
     * argv element containing spaces (a shell-quoted {@code "class Foo"}) stays one argument. The
     * first token is the exception, and only when it is explicit: {@code cadet "/ls src"} hands over
     * a whole command line in one element, and reading that as a command <em>name</em> would report
     * "Unknown command: ls src" for something the tool has already understood is a command. It is
     * split by the tokenizer the shell prompt uses, so a quoted argument means the same thing
     * whichever door it arrives by. A bare {@code cadet "ls src"} is still a message for the model:
     * without the slash there is nothing to tell it apart from a sentence that opens with a command
     * name, and guessing would turn "read the design doc and summarise it" into a file called "the".</p>
     *
     * @param argv          the raw argument vector (may be {@code null} or empty)
     * @param knownCommands the registered command names, lower-cased
     * @param mode          how permissive bare input should be
     * @return the routing decision, never {@code null}
     */
    public static Routed route(String[] argv, Set<String> knownCommands, Mode mode) {
        if (hasBlankHead(argv)) {
            return EMPTY_RESULT;
        }
        String head = argv[0].trim();
        if (head.startsWith("//")) {
            String[] copy = argv.clone();
            copy[0] = head.substring(1);
            return Routed.chat(String.join(" ", copy), null);
        }
        Set<String> known = normalizeKnown(knownCommands);
        String[]    rest  = tail(argv);
        if (head.charAt(0) == COMMAND_PREFIX) {
            return routeSlashedArgv(head.substring(1).trim(), rest, known);
        }
        String name = normalizeName(head);
        if (!known.contains(name)) {
            return Routed.chat(String.join(" ", argv), null);
        }
        return mode == Mode.ARGV ? Routed.bareCommand(name, rest)
                                 : Routed.chat(String.join(" ", argv), name);
    }

    /** Whether an argument vector has no first token to route on. */
    private static boolean hasBlankHead(String[] argv) {
        return argv == null || argv.length == 0 || argv[0] == null || argv[0].trim().isEmpty();
    }

    /**
     * Routes an argument vector whose first token starts with {@code /}.
     *
     * @param head  the first token without its slash, trimmed
     * @param rest  the tokens after the first
     * @param known the registered command names, normalised
     * @return the command it names, or the empty result when it names nothing
     */
    private static Routed routeSlashedArgv(String head, String[] rest, Set<String> known) {
        if (head.isEmpty()) {
            return EMPTY_RESULT;
        }
        if (!hasSpace(head)) {
            return Routed.slashedCommand(normalizeName(head), rest, known);
        }
        String[] tokens = CommandLineTokenizer.tokenize(head);
        if (tokens.length == 0) {
            return EMPTY_RESULT;
        }
        return Routed.slashedCommand(normalizeName(tokens[0]), joined(tail(tokens), rest), known);
    }

    /** Whether a token is really a whole line that a quoting shell handed over in one piece. */
    private static boolean hasSpace(String token) {
        for (int at = 0; at < token.length(); at++) {
            if (Character.isWhitespace(token.charAt(at))) {
                return true;
            }
        }
        return false;
    }

    /** The arguments found inside the first token, followed by the ones that came after it. */
    private static String[] joined(String[] first, String[] second) {
        if (second.length == 0) {
            return first;
        }
        String[] all = new String[first.length + second.length];
        System.arraycopy(first, 0, all, 0, first.length);
        System.arraycopy(second, 0, all, first.length, second.length);
        return all;
    }

    /**
     * Suggests registered command names close to {@code name}, best match first. Used to turn
     * "Unknown command: raed" into an actionable message instead of a silent fallback.
     *
     * @param name          the name the user typed
     * @param knownCommands the registered command names
     * @param limit         the maximum number of suggestions
     * @return matching names, closest first; never {@code null}
     */
    public static List<String> suggest(String name, Set<String> knownCommands, int limit) {
        return CommandNameSuggestions.suggest(name, knownCommands, limit);
    }

    /**
     * The registered command names in the form routing compares them in, blanks dropped.
     *
     * @param knownCommands the names as registered; may be {@code null}
     * @return the normalised names, in their original order; never {@code null}
     */
    static Set<String> normalizeKnown(Set<String> knownCommands) {
        if (knownCommands == null || knownCommands.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String command : knownCommands) {
            if (command != null && !command.trim().isEmpty()) {
                normalized.add(normalizeName(command));
            }
        }
        return normalized;
    }

    /**
     * A command name in the form routing compares it in.
     *
     * @param raw the name as typed or registered
     * @return the name trimmed and lower-cased
     */
    static String normalizeName(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
