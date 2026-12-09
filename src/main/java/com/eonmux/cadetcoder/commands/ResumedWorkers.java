package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerResult;
import com.eonmux.cadetcoder.agents.WorkerTask;
import com.eonmux.cadetcoder.resume.ResumeBriefing;
import com.eonmux.cadetcoder.session.ResumePoint;

import java.util.ArrayList;
import java.util.List;

/**
 * An interrupted workers run, split into the results it keeps and the tasks it runs again.
 *
 * <p>A worker that finished keeps its result. A worker that was stopped part-way starts its task
 * again, told that it was interrupted and what it printed before it was stopped.</p>
 *
 * <p>Immutable, and so safe to share between threads.</p>
 *
 * @param kept  the results of the workers that finished, in the saved order
 * @param tasks the tasks to run again, in the saved order
 */
record ResumedWorkers(List<WorkerResult> kept, List<WorkerTask> tasks) {

    ResumedWorkers {
        kept  = List.copyOf(kept);
        tasks = List.copyOf(tasks);
    }

    /**
     * Splits the saved workers of an interrupted run.
     *
     * @param workers        how far each worker got
     * @param sharedBriefing the run's shared briefing
     * @param briefing       what else each worker run again is told about the interrupt, or empty
     * @return the kept results and the tasks to run again
     */
    static ResumedWorkers from(List<ResumePoint.Worker> workers, String sharedBriefing,
                               String briefing) {
        List<WorkerResult> kept  = new ArrayList<>();
        List<WorkerTask>   tasks = new ArrayList<>();
        for (ResumePoint.Worker worker : workers) {
            if (worker.finished()) {
                kept.add(new WorkerResult(new WorkerTask(worker.index(), worker.task(), sharedBriefing),
                                          WorkerResult.Status.valueOf(worker.status()),
                                          worker.output(), 0, null));
            } else {
                tasks.add(new WorkerTask(worker.index(), worker.task(),
                                         againBriefing(sharedBriefing, worker, briefing)));
            }
        }
        return new ResumedWorkers(kept, tasks);
    }

    /**
     * The briefing a worker gets when its task is run again.
     *
     * @param shared   the run's shared briefing
     * @param worker   how far the worker got before
     * @param briefing what else it is told about the interrupt, or empty
     * @return the briefing
     */
    static String againBriefing(String shared, ResumePoint.Worker worker, String briefing) {
        StringBuilder text = new StringBuilder(shared);
        text.append(text.length() == 0 ? "" : "\n\n")
            .append("The user interrupted an earlier run of this task, and has now resumed it.");
        if (briefing != null && !briefing.isBlank()) {
            text.append('\n').append(briefing.strip());
        }
        if (!worker.output().isEmpty()) {
            text.append("\nWhat the earlier worker printed before it was stopped:\n")
                .append(String.join("\n", worker.output()));
        }
        return text.append('\n').append(ResumeBriefing.STOPPED_IS_NOT_REFUSED)
                   .append('\n').append(ResumeBriefing.CARRY_ON).toString();
    }
}
