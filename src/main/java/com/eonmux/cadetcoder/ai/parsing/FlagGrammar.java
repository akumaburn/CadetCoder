package com.eonmux.cadetcoder.ai.parsing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The flags one command takes, and how a tokenized argument line is split into those flags and the
 * positionals around them.
 *
 * <p>Every command reads its line by the same rules: a bare {@code --} ends the flags, as it does in
 * a shell; a switch records {@code true}; a value flag takes its value either joined
 * ({@code --key=value}) or as the next token; and any other token that begins with {@code -} is
 * dropped rather than mistaken for a positional -- an unrecognised flag folded into a positional
 * turns {@code --line-number} into a search path.</p>
 *
 * <p>The two dialects differ only where the commands behind them do. {@link #posix} takes a bundle
 * of short switches such as {@code -la} apart and accepts the joined form for every value flag;
 * {@link #longJoinsOnly} accepts the joined form only for a flag spelled with {@code --} and takes
 * no bundle apart, which is how {@code grep} and {@code glob} parse their own options.</p>
 *
 * <p>Immutable, so one grammar may be shared by every thread that reads a line.</p>
 */
final class FlagGrammar {

    /** How a grammar spells the forms that not every command accepts. */
    private enum Dialect {
        POSIX,
        LONG_JOINS_ONLY
    }

    private final Map<String, String> switches;
    private final Map<String, String> valueFlags;
    private final Dialect             dialect;

    private FlagGrammar(Map<String, String> switches, Map<String, String> valueFlags, Dialect dialect) {
        this.switches   = Map.copyOf(switches);
        this.valueFlags = Map.copyOf(valueFlags);
        this.dialect    = dialect;
    }

    /**
     * A grammar that takes bundled short switches apart and joins a value to any value flag.
     *
     * @param switches   flag token to parameter name, for flags that take no value
     * @param valueFlags flag token to parameter name, for flags that take one
     * @return the grammar
     */
    static FlagGrammar posix(Map<String, String> switches, Map<String, String> valueFlags) {
        return new FlagGrammar(switches, valueFlags, Dialect.POSIX);
    }

    /**
     * A grammar that joins a value only to a flag spelled with {@code --}, and reads no bundles.
     *
     * @param switches   flag token to parameter name, for flags that take no value
     * @param valueFlags flag token to parameter name, for flags that take one
     * @return the grammar
     */
    static FlagGrammar longJoinsOnly(Map<String, String> switches, Map<String, String> valueFlags) {
        return new FlagGrammar(switches, valueFlags, Dialect.LONG_JOINS_ONLY);
    }

    /**
     * What one argument line says.
     *
     * @param positionals the tokens that are not flags, in the order they appeared
     * @param flags       parameter name to value for every flag recognised, the last one written
     *                    winning; a switch's value is {@link Boolean#TRUE}
     */
    record Reading(List<String> positionals, Map<String, Object> flags) {

        Reading {
            positionals = List.copyOf(positionals);
            flags       = Collections.unmodifiableMap(new LinkedHashMap<>(flags));
        }
    }

    /**
     * Splits a tokenized argument line into its flags and positionals.
     *
     * @param args the tokens
     * @return the flags and the positionals
     */
    Reading read(String[] args) {
        List<String>        positionals = new ArrayList<>();
        Map<String, Object> flags       = new LinkedHashMap<>();
        int                 at          = 0;
        while (at < args.length) {
            if (SearchParameters.END_OF_FLAGS.equals(args[at])) {
                positionals.addAll(List.of(args).subList(at + 1, args.length));
                break;
            }
            at += 1 + readToken(args, at, flags, positionals);
        }
        return new Reading(positionals, flags);
    }

    /**
     * Reads the token at {@code index}.
     *
     * @return how many tokens after it were consumed as its value
     */
    private int readToken(String[] args, int index, Map<String, Object> flags, List<String> positionals) {
        String token = args[index];
        if (readBundle(token, flags) || readJoinedValue(token, flags)) {
            return 0;
        }
        if (valueFlags.containsKey(token) && hasValueAt(args, index)) {
            flags.put(valueFlags.get(token), args[index + 1]);
            return 1;
        }
        if (switches.containsKey(token)) {
            flags.put(switches.get(token), Boolean.TRUE);
        } else if (!token.startsWith("-")) {
            positionals.add(token);
        }
        return 0;
    }

    /**
     * Records a value flag written with its value joined, such as {@code --path=src}.
     *
     * @return whether the token was such a flag and is now recorded
     */
    private boolean readJoinedValue(String token, Map<String, Object> flags) {
        int equals = token.indexOf('=');
        if (equals <= 0) {
            return false;
        }
        String name = token.startsWith("-") ? token.substring(0, equals) : token;
        if (!valueFlags.containsKey(name) || !joinsValueTo(name)) {
            return false;
        }
        flags.put(valueFlags.get(name), token.substring(equals + 1));
        return true;
    }

    private boolean joinsValueTo(String flag) {
        return dialect == Dialect.POSIX || flag.startsWith("--");
    }

    /**
     * Records a bundle of short switches, such as {@code -la}, as the switches it stands for.
     *
     * <h2>Why a bundle is taken apart before the flag tables are consulted</h2>
     *
     * <p>{@code -la} is not a key in any table, so it took the "unrecognized flag" path and was
     * dropped -- {@code ls -la src} listed {@code src} as though neither flag had been written, and
     * the model was given a plain listing it had not asked for with no sign that anything was
     * ignored. A bundle is taken apart only when EVERY letter in it is a known switch; anything else
     * (a short flag that takes a value, an unknown letter) is left alone for the remaining rules, so
     * a bundle is never half-read.</p>
     *
     * @return whether the token was such a bundle and is now recorded
     */
    private boolean readBundle(String token, Map<String, Object> flags) {
        if (dialect != Dialect.POSIX || !isShortBundle(token)) {
            return false;
        }
        for (int i = 1; i < token.length(); i++) {
            if (!switches.containsKey("-" + token.charAt(i))) {
                return false;
            }
        }
        for (int i = 1; i < token.length(); i++) {
            flags.put(switches.get("-" + token.charAt(i)), Boolean.TRUE);
        }
        return true;
    }

    private static boolean isShortBundle(String token) {
        return token.length() > 2 && token.charAt(0) == '-' && token.charAt(1) != '-'
               && token.indexOf('=') < 0;
    }

    /**
     * Whether the token after {@code index} can serve as a value for the flag at {@code index}.
     *
     * <p>A value flag must not consume a token that is itself a flag. {@code --path -p} is malformed,
     * and taking {@code -p} as the path produces {@code --path=-p}, which the command's parser
     * rejects -- turning a recoverable typo into a failed action. The joined form is unaffected, so a
     * value that genuinely begins with {@code -} is still expressible.</p>
     */
    private static boolean hasValueAt(String[] args, int index) {
        return index + 1 < args.length && !args[index + 1].startsWith("-");
    }
}
