package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a {@code todowrite} invocation asks for: the action, the task text, and the options.
 *
 * <p>Immutable once parsed.</p>
 */
final class TodoArguments {

    /** What the invocation does to the list. */
    enum Action {
        ADD, UPDATE, REMOVE, CLEAR
    }

    private static final Set<String> VALUED_OPTIONS =
            Set.of("-s", "--status", "-p", "--priority", "-i", "--id");

    private static final String STATUS   = "status";
    private static final String PRIORITY = "priority";
    private static final String ID       = "id";

    private final Action              action;
    private final String              content;
    private final Map<String, String> options;
    private final String              unknownOption;

    private TodoArguments(Action action, String content, Map<String, String> options,
                          String unknownOption) {
        this.action        = action;
        this.content       = content;
        this.options       = Map.copyOf(options);
        this.unknownOption = unknownOption;
    }

    /**
     * Reads the arguments of one invocation.
     *
     * <p>A first token that is not a known action makes the whole invocation an implicit
     * {@code add <text>}, so a bare {@code todowrite <free text>} still creates a to-do; that token
     * is then part of the text. {@code -s=<v>}, {@code -p=<v>} and {@code -i=<v>} are accepted as
     * well as the space-separated form, so the option syntax the command catalog promises the model
     * works here.</p>
     *
     * @param args the arguments; at least one
     * @return what they ask for
     */
    static TodoArguments parse(String[] args) {
        String[] expanded    = CommandOptions.expandInlineValues(args, VALUED_OPTIONS);
        Action   named       = actionNamed(expanded[0].toLowerCase());
        int      parseStart  = named == null ? 0 : 1;
        Map<String, String> options = new HashMap<>();
        List<String>        words   = new ArrayList<>();
        for (int i = parseStart; i < expanded.length; i++) {
            String option = optionNamed(expanded[i]);
            if (option != null && i + 1 < expanded.length) {
                options.put(option, expanded[++i]);
            } else if (looksLikeAnOption(expanded[i])) {
                return new TodoArguments(Action.ADD, "", Map.of(), expanded[i]);
            } else {
                words.add(expanded[i]);
            }
        }
        return new TodoArguments(named == null ? Action.ADD : named, String.join(" ", words),
                                 options, null);
    }

    /** @return what the invocation does */
    Action action() {
        return action;
    }

    /** @return the task text, the words that are not options joined by spaces */
    String content() {
        return content;
    }

    /** @return the {@code --status} value lower-cased, or {@code null} when none was given */
    String status() {
        String status = options.get(STATUS);
        return status == null ? null : status.toLowerCase();
    }

    /** @return the {@code --priority} value lower-cased, or {@code medium} when none was given */
    String priority() {
        return options.getOrDefault(PRIORITY, "medium").toLowerCase();
    }

    /** @return the task the invocation names: its {@code --id} when given, else its text */
    String target() {
        return options.getOrDefault(ID, content);
    }

    /**
     * An option the command does not know.
     *
     * <p>Without this, a mistyped or invented flag would fall through to the content and become a
     * task literally named "--clear-completed". A to-do list nobody asked for is worse than a
     * refusal.</p>
     *
     * @return the first such option, or empty when every option is known
     */
    Optional<String> unknownOption() {
        return Optional.ofNullable(unknownOption);
    }

    private static Action actionNamed(String word) {
        for (Action candidate : Action.values()) {
            if (candidate.name().toLowerCase(Locale.ROOT).equals(word)) {
                return candidate;
            }
        }
        return null;
    }

    private static String optionNamed(String token) {
        switch (token) {
            case "-s":
            case "--status":
                return STATUS;
            case "-p":
            case "--priority":
                return PRIORITY;
            case "-i":
            case "--id":
                return ID;
            default:
                return null;
        }
    }

    /**
     * Whether a token reads as an option rather than as task text.
     *
     * <p>A single {@code -} and a bare negative number are ordinary content; two or more leading
     * dashes, or a dash followed by a letter, are somebody trying to pass a flag.</p>
     */
    private static boolean looksLikeAnOption(String token) {
        if (token == null || token.length() < 2 || token.charAt(0) != '-') {
            return false;
        }
        return token.charAt(1) == '-' || Character.isLetter(token.charAt(1));
    }
}
