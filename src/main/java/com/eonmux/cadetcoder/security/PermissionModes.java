package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.ConfigManager;
import com.eonmux.cadetcoder.config.Configuration;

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
 * <p>The choice is held for the whole process rather than per thread, because a worker or a
 * background command started under one mode belongs to the same session and the same person.</p>
 */
public final class PermissionModes {

    /** The person's choice for this session, or {@code null} while they have made none. */
    private static volatile PermissionMode chosen;

    private PermissionModes() {
    }

    /**
     * @return the mode in force
     */
    public static PermissionMode current() {
        PermissionMode choice = chosen;
        if (choice != null) {
            return choice;
        }
        Configuration.SecurityConfig security = ConfigManager.getInstance().getConfig().getSecurity();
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
     * <p>A configuration that cannot be read does not say "auto" or "allow", so it is read as
     * {@link PermissionMode#ASK}, the mode that lets nothing through on its own.</p>
     *
     * @return the mode that answers
     */
    public static PermissionMode approval() {
        try {
            PermissionMode mode = current();
            if (mode != PermissionMode.READ_ONLY) {
                return mode;
            }
            return configuredApproval(ConfigManager.getInstance().getConfig().getSecurity());
        } catch (RuntimeException unreadable) {
            return PermissionMode.ASK;
        }
    }

    /**
     * Sets the mode for the rest of the session.
     *
     * @param mode the mode; {@code null} goes back to the configuration's
     */
    public static void choose(PermissionMode mode) {
        chosen = mode;
    }

    /**
     * Moves to the next mode, as {@code Shift+Tab} does.
     *
     * @return the mode now in force
     */
    public static PermissionMode cycle() {
        PermissionMode next = current().next();
        chosen = next;
        return next;
    }

    /** @return whether the person chose the mode in this session, rather than the configuration */
    public static boolean isChosen() {
        return chosen != null;
    }

    private static PermissionMode configuredApproval(Configuration.SecurityConfig security) {
        PermissionMode configured = PermissionMode.parse(security.getCommandApproval())
                                                  .orElse(PermissionMode.ASK);
        // security.commandApproval does not hold read-only; readOnlyMode is that setting.
        return configured == PermissionMode.READ_ONLY ? PermissionMode.ASK : configured;
    }
}
