package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.util.Objects;

/**
 * What the actions a model proposes are held to: the run's safety policy, what a walk of the
 * project skips and where earlier walks found the files an action named without a path, and how
 * many workers run at once, which the command list the model is shown states.
 *
 * <p>Immutable as a holder; the parts it holds are the run's own.</p>
 *
 * @param safeguards the run's safety policy: the file and command rules, the security settings and
 *                   the permission mode
 * @param treeWalk   what a walk of the project skips
 * @param workers    the run's worker pool
 * @param foundFiles where the run's walks of the project found the files actions named, and which
 *                   names they did not find
 */
public record ActionRules(Safeguards safeguards, ProjectTreeWalk treeWalk, WorkerPool workers,
                          FileSearchMemory foundFiles) {

    /**
     * Refuses a missing part, which a run would otherwise fail on only once an action reached it.
     *
     * @param safeguards the run's safety policy
     * @param treeWalk   what a walk of the project skips
     * @param workers    the run's worker pool
     * @param foundFiles what the run's walks of the project found
     */
    public ActionRules {
        Objects.requireNonNull(safeguards, "safeguards");
        Objects.requireNonNull(treeWalk, "treeWalk");
        Objects.requireNonNull(workers, "workers");
        Objects.requireNonNull(foundFiles, "foundFiles");
    }
}
