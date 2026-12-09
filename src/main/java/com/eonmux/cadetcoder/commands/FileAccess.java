package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.util.Objects;

/**
 * What a command that searches or reads the project consults: the file rules that decide whether a
 * file may be opened, and what a walk of the project skips.
 *
 * <p>Immutable; both parts are thread-safe.</p>
 *
 * @param rules    the run's file rules
 * @param treeWalk what a walk of the project skips
 */
public record FileAccess(SecurityValidator rules, ProjectTreeWalk treeWalk) {

    /** Refuses a missing part, which the command would otherwise find only while it runs. */
    public FileAccess {
        Objects.requireNonNull(rules, "rules");
        Objects.requireNonNull(treeWalk, "treeWalk");
    }
}
