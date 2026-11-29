package com.eonmux.cadetcoder.security;

import java.util.Locale;
import java.util.Optional;

/**
 * Who decides whether a command or an edit that needs approval goes ahead.
 *
 * <p>No mode changes what the static screens refuse: a program on the dangerous list, a
 * credential file and a protected system path are refused in every mode. No mode answers the
 * questions only the person may answer, such as a force push. A mode decides the questions that
 * are left.</p>
 */
public enum PermissionMode {

    /** The person at the terminal is asked. */
    ASK("ask", "you decide"),

    /** The model is asked, in a request of its own. */
    AUTO("auto", "AI decides"),

    /** What needs approval goes ahead without anyone being asked. */
    ALLOW("allow", "runs without asking"),

    /** Nothing in the project is changed. */
    READ_ONLY("read-only", "nothing changes");

    private final String name;
    private final String meaning;

    PermissionMode(String name, String meaning) {
        this.name    = name;
        this.meaning = meaning;
    }

    /** @return the name the mode is typed and shown as */
    public String label() {
        return name;
    }

    /** @return what the mode does, in a few words */
    public String meaning() {
        return meaning;
    }

    /**
     * The mode {@code Shift+Tab} moves to.
     *
     * <p>From the default, the first press gives the most permissive mode, the next one the most
     * restrictive, and the one after that asks the person.</p>
     *
     * @return the next mode in the cycle
     */
    public PermissionMode next() {
        switch (this) {
            case AUTO:
                return ALLOW;
            case ALLOW:
                return READ_ONLY;
            case READ_ONLY:
                return ASK;
            case ASK:
            default:
                return AUTO;
        }
    }

    /**
     * Reads a mode as a person or a configuration file writes it.
     *
     * <p>{@code manual} is the name {@code security.commandApproval} used for {@link #ASK} before
     * the modes had names of their own, and configuration files still hold it.</p>
     *
     * @param text the name, in any case
     * @return the mode, or empty when the text names none
     */
    public static Optional<PermissionMode> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String name = text.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        switch (name) {
            case "ask":
            case "manual":
                return Optional.of(ASK);
            case "auto":
                return Optional.of(AUTO);
            case "allow":
                return Optional.of(ALLOW);
            case "read-only":
            case "readonly":
                return Optional.of(READ_ONLY);
            default:
                return Optional.empty();
        }
    }

    /** @return the names a mode may be given, for a message that lists them */
    public static String names() {
        return "ask, auto, allow or read-only";
    }
}
