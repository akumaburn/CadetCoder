package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.jobs.BackgroundJob;

/** How a background job is doing, in the one word every {@code job} listing shows. */
final class JobOutcome {

    private JobOutcome() {
    }

    /**
     * @param job the job
     * @return {@code running}, {@code stopped}, {@code ok}, or {@code exit} and the code
     */
    static String of(BackgroundJob job) {
        switch (job.state()) {
            case RUNNING:
                return "running";
            case STOPPED:
                return "stopped";
            default:
                int code = job.exitCode().orElse(-1);
                return code == 0 ? "ok" : "exit " + code;
        }
    }
}
