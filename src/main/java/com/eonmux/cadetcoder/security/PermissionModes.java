package com.eonmux.cadetcoder.security;


import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.config.SecurityConfig;
import java.util.Objects;

/**
 * The permission mode this session is in.
 *
 * <h2>Where the mode comes from</h2>
 *
 * <p>Until the person chooses one, the mode is the configuration's: {@code read-only} when
 * {@code security.readOnlyMode} is set, otherwise {@code security.commandApproval}. A choice made
 * with {@code Shift+Tab}, {@code /permissions} or {@code --permissions} lasts for the rest of the
 * session and is not saved. {@code config security.commandApproval} is what saves one.</p>
 *
 * <p>One instance serves the whole run rather than one per thread, because a worker or a background
 * command started under one mode belongs to the same session and the same person.</p>
 *
 * <p>Thread-safe: the choice is one volatile reference, so every thread sees the latest one.</p>
 */
public final class PermissionModes {

    /** The security settings, read whenever no choice has been made. */
    private final SecurityConfig security;

    /** The person's choice for this session, or {@code null} while they have made none. */
    private volatile PermissionMode chosen;

    /**
     * @param security the security settings whose mode is in force until the person chooses one
     */
    public PermissionModes(SecurityConfig security) {
        this.security = Objects.requireNonNull(security, "security");
    }

    /**
     * @return the mode in force
     */
    public PermissionMode current() {
        PermissionMode choice = chosen;
        if (choice != null) {
            return choice;
        }
        if (security.isReadOnlyMode()) {
            return PermissionMode.READ_ONLY;
        }
        return configuredApproval(security);
    }

    /**
     * Who answers an approval question now: {@link PermissionMode#ASK}, {@link PermissionMode#AUTO}
     * or {@link PermissionMode#ALLOW}.
     *
     * <p>A read-only session asks few questions, because the commands that change something are
     * refused before anyone is asked. The ones left are answered as the configuration says.</p>
     *
     * @return the mode that answers
     */
    public PermissionMode approval() {
        PermissionMode mode = current();
        if (mode != PermissionMode.READ_ONLY) {
            return mode;
        }
        return configuredApproval(security);
    }

    /**
     * Sets the mode for the rest of the session.
     *
     * @param mode the mode; {@code null} goes back to the configuration's
     */
    public void choose(PermissionMode mode) {
        chosen = mode;
    }

    /**
     * Moves to the next mode, as {@code Shift+Tab} does.
     *
     * @return the mode now in force
     */
    public PermissionMode cycle() {
        PermissionMode next = current().next();
        chosen = next;
        return next;
    }

    /** @return whether the person chose the mode in this session, rather than the configuration */
    public boolean isChosen() {
        return chosen != null;
    }

    private static PermissionMode configuredApproval(SecurityConfig security) {
        PermissionMode configured = PermissionMode.parse(security.getCommandApproval())
                                                  .orElse(PermissionMode.ASK);
        // security.commandApproval does not hold read-only; readOnlyMode is that setting.
        return configured == PermissionMode.READ_ONLY ? PermissionMode.ASK : configured;
    }
}
