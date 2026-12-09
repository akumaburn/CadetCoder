package com.eonmux.cadetcoder.agents;

import java.util.List;

/**
 * What one worker produced, and how it ended.
 *
 * <p>Immutable, so the worker's thread, the shell rendering it and whatever inspects it afterwards
 * can all read it without coordinating.</p>
 *
 * @param task           the worker's assignment
 * @param status         how it ended; {@code null} is taken as {@link Status#FAILED}
 * @param output         every line the worker printed, in order; {@code null} is taken as none
 * @param durationMillis how long it ran; a negative figure is taken as zero
 * @param failure        why the worker failed, or {@code null} when it did not
 */
public record WorkerResult(WorkerTask task, Status status, List<String> output,
                           long durationMillis, String failure) {

    /** How a worker's run finished. */
    public enum Status {
        /** Ran to completion. */
        COMPLETED,
        /** Ran, but reported failure. */
        FAILED,
        /** Stopped before finishing, by the user or by a shutdown. */
        INTERRUPTED
    }

    public WorkerResult {
        status         = status == null ? Status.FAILED : status;
        output         = output == null ? List.of() : List.copyOf(output);
        durationMillis = Math.max(0, durationMillis);
    }

    /** @return whether this worker finished its task */
    public boolean succeeded() {
        return status == Status.COMPLETED;
    }
}
