package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.Notices;
import com.eonmux.cadetcoder.config.SecurityConfig;

import java.util.Objects;

/**
 * The run's safety policy, as the code that decides whether to open a file or run a command
 * consults it: the rules for files and command lines, the security settings, and the permission
 * mode with what {@code read-only} forbids.
 *
 * <p>They are held together because every such decision reads more than one of them: whether a
 * held file may be put to the person depends on the rule that holds it and on the mode, and
 * whether a command line runs depends on the screen, the settings and the mode. Code that needs
 * only one of them takes that one.</p>
 *
 * <p>Thread-safe as far as the parts it holds are: its own fields are final.</p>
 */
public final class Safeguards {

    private final SecurityValidator            rules;
    private final SecurityConfig settings;
    private final PermissionModes              modes;
    private final ReadOnlyGuard                readOnly;

    /**
     * @param rules    the rules for files and command lines
     * @param settings the security settings
     * @param modes    the run's permission modes
     * @param refusals how a refusal is told to the person
     */
    public Safeguards(SecurityValidator rules, SecurityConfig settings,
                      PermissionModes modes, Notices refusals) {
        this.rules    = Objects.requireNonNull(rules, "rules");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.modes    = Objects.requireNonNull(modes, "modes");
        this.readOnly = new ReadOnlyGuard(modes, refusals);
    }

    /** @return the rules for files and command lines */
    public SecurityValidator rules() {
        return rules;
    }

    /** @return the security settings */
    public SecurityConfig settings() {
        return settings;
    }

    /** @return the run's permission modes */
    public PermissionModes modes() {
        return modes;
    }

    /** @return what {@code read-only} forbids */
    public ReadOnlyGuard readOnly() {
        return readOnly;
    }
}
