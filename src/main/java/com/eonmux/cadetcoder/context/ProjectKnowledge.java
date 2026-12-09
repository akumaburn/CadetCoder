package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.git.RepositoryContext;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * What a prompt can tell the model about the project: what its CADET.md says, where its
 * repository stands, and what its search index finds for a request.
 *
 * <p>Each part is the run's own and read when a prompt is written. The CADET.md and the index are
 * opened by the first prompt that needs them.</p>
 *
 * <p>Immutable as a holder.</p>
 *
 * @param context    the project context, read from the nearest CADET.md on first use
 * @param repository the state of the repository the project lives in, as the user asked to be told
 * @param index      the project's search index, opened on first use
 */
public record ProjectKnowledge(Supplier<ProjectContext> context, RepositoryContext repository,
                               ContextEngineSource index) {

    /**
     * Refuses a missing part, which a prompt would otherwise fail on when it is written.
     *
     * @param context    the project context
     * @param repository the repository's state
     * @param index      the search index
     */
    public ProjectKnowledge {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(repository, "repository");
        Objects.requireNonNull(index, "index");
    }
}
