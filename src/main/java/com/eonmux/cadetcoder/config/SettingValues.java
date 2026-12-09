package com.eonmux.cadetcoder.config;


import java.util.Optional;

/**
 * Reads a value typed for a setting as the type the setting holds, and refuses one it cannot hold.
 *
 * <h2>Why the range is checked here rather than where the value is used</h2>
 *
 * <p>A value of the right type can still be one nothing can work with. {@code context.maxFiles 0}
 * reaches Lucene's searcher, which refuses a count of zero, so every request that consults the
 * index would fail from then on, for a setting the tool said it had accepted. Refused at the point
 * it is typed, the user is told which value is wrong while they still have it in front of them.</p>
 *
 * <p>Every refusal is an {@link IllegalArgumentException} whose message names the setting and the
 * value, so {@code cadet config} can print it as it stands.</p>
 *
 * <p>Stateless, and safe to use from any thread.</p>
 */
final class SettingValues {

    private SettingValues() {
    }

    /**
     * A boolean setting is refused unless it is literally true or false.
     *
     * <p>{@code Boolean.parseBoolean} maps everything that is not "true" to false, so
     * {@code config security.readOnlyMode yes} would quietly turn read-only mode OFF while
     * reporting that it was set.</p>
     *
     * @param property the setting's name, for the message
     * @param value    what the user typed
     * @return the value
     */
    static boolean asBoolean(String property, String value) {
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw new IllegalArgumentException(
                property + " takes true or false, not '" + value + "'.");
    }

    /**
     * A whole number that has to be at least {@code floor}.
     *
     * @param property the setting's name, for the message
     * @param value    what the user typed
     * @param floor    the smallest value this setting can mean anything at
     * @return the parsed number
     */
    static int atLeast(String property, String value, int floor) {
        int number = asInt(property, value);
        if (number < floor) {
            throw new IllegalArgumentException(
                    property + " must be at least " + floor + "; '" + value + "' is not.");
        }
        return number;
    }

    /**
     * A number that has to fall between {@code low} and {@code high}, both included.
     *
     * @param property the setting's name, for the message
     * @param value    what the user typed
     * @param low      the smallest value this setting can mean anything at
     * @param high     the largest
     * @return the parsed number
     */
    static double within(String property, String value, double low, double high) {
        double number = asDouble(property, value);
        if (number < low || number > high) {
            throw new IllegalArgumentException(
                    property + " must be between " + low + " and " + high
                    + "; '" + value + "' is not.");
        }
        return number;
    }

    /**
     * The verbosity level, which is one of three and not a number on a scale.
     *
     * <p>A level above {@code VERBOSE} reads as verbose to code that compares ordinals and as
     * neither to code that compares for equality, so {@code 99} would not make the tool louder, it
     * would make it inconsistent, and one of the things it switches on prints entire prompts, with
     * their file contents, to the terminal.</p>
     *
     * @param property the setting's name, for the message
     * @param value    what the user typed
     * @return the level
     */
    static int withinLevels(String property, String value) {
        int highest = UiConfig.VERBOSITY.values().length - 1;
        int level   = asInt(property, value);
        if (level < 0 || level > highest) {
            throw new IllegalArgumentException(
                    property + " is 0 (minimal), 1 (normal) or 2 (verbose); '" + value + "' is not.");
        }
        return level;
    }

    /**
     * One of the names for who approves a shell command: {@code auto}, {@code ask} (or
     * {@code manual}) or {@code allow}.
     *
     * <p>Refused rather than silently defaulted, because the modes decide the same question
     * differently: a typo that fell back to {@code ask} would look like the model never being
     * asked, and one that fell back to {@code auto} would look like the person never being asked.
     * {@code read-only} is refused here because {@code security.readOnlyMode} is that setting.</p>
     *
     * @param property the setting being written, for the message
     * @param value    what the user typed
     * @return the mode name, lower-cased
     */
    static String asApprovalMode(String property, String value) {
        Optional<PermissionMode> mode = PermissionMode.parse(value);
        if (mode.isPresent() && mode.get() != PermissionMode.READ_ONLY) {
            return mode.get().label();
        }
        throw new IllegalArgumentException(
                property + " is auto (the model decides), ask (the person at the terminal decides) "
                + "or allow (nobody is asked), not '" + value + "'. Read-only is "
                + "security.readOnlyMode.");
    }

    /**
     * A worker count the pool can actually run.
     *
     * <p>Refused here rather than clamped, because this is the moment the user is present to be
     * told. {@code performance.threads 40} is someone expecting forty workers, and silently giving
     * them eight while reporting success would hide exactly what they asked about.</p>
     *
     * @param property the setting's name, for the message
     * @param value    what the user typed
     * @return the worker count
     */
    static int withinWorkerRange(String property, String value) {
        int threads = asInt(property, value);
        if (threads < 1 || threads > PerformanceConfig.MAX_THREADS) {
            throw new IllegalArgumentException(property + " is between 1 and "
                    + PerformanceConfig.MAX_THREADS
                    + " workers at a time; '" + value + "' is not. The ceiling is the provider's "
                    + "rate limit rather than the machine's: every worker is a full agent loop "
                    + "against one account.");
        }
        return threads;
    }

    /**
     * Splits a comma-separated value into a list setting's entries.
     *
     * <p>Splitting only. Trimming and dropping blanks, which is what makes a trailing comma
     * harmless, belong to the setter, which has to do them anyway for the entries that arrive from
     * {@code config.json} instead of from here; doing them twice would be two rules that can
     * disagree.</p>
     *
     * @param value the value as typed; {@code null} is an empty list
     * @return the entries, for {@link Configuration} to sanitize
     */
    static String[] asList(String value) {
        return value == null ? new String[0] : value.split(",");
    }

    private static int asInt(String property, String value) {
        String refusal = property + " takes a whole number, not '" + value + "'.";
        if (value == null) {
            throw new IllegalArgumentException(refusal);
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException notANumber) {
            throw new IllegalArgumentException(refusal, notANumber);
        }
    }

    private static double asDouble(String property, String value) {
        String refusal = property + " takes a number, not '" + value + "'.";
        if (value == null) {
            throw new IllegalArgumentException(refusal);
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException notANumber) {
            throw new IllegalArgumentException(refusal, notANumber);
        }
    }
}
