package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The parsed form of a {@code workers} invocation: a briefing, a step budget, and one task per
 * worker, with every argument that is neither a task nor an option kept as a refusal.
 *
 * <p>Immutable, and so safe to share between threads.</p>
 *
 * @param tasks    one task per worker, in the order given
 * @param refused  arguments that are not tasks and are not options either, each already a sentence
 * @param briefing what every worker is told besides its task, or empty
 * @param maxSteps the per-worker step budget
 */
record WorkersInvocation(List<String> tasks, List<String> refused, String briefing, int maxSteps) {

    /** Per-worker step budget when none is given; keeps one worker from consuming the whole run. */
    static final int DEFAULT_WORKER_STEPS = 12;

    private static final Set<String> BRIEFING_OPTIONS  = Set.of("-b", "--briefing");
    private static final Set<String> MAX_STEPS_OPTIONS = Set.of("-m", "--max-steps");

    /** Options that mean nothing without the word after them. */
    private static final Set<String> TAKES_A_VALUE = Set.of("-b", "--briefing", "-m", "--max-steps");

    WorkersInvocation {
        tasks   = List.copyOf(tasks);
        refused = List.copyOf(refused);
    }

    /**
     * Reads an invocation from the command's arguments.
     *
     * @param args the arguments after any verb; null entries are skipped
     * @return the invocation they describe
     */
    static WorkersInvocation parse(String[] args) {
        List<String> tasks    = new ArrayList<>();
        List<String> refused  = new ArrayList<>();
        String       briefing = "";
        int          maxSteps = DEFAULT_WORKER_STEPS;
        for (int i = 0; i < args.length; i++) {
            String  arg      = args[i] == null ? "" : args[i].trim();
            boolean hasValue = i + 1 < args.length;
            if (arg.isEmpty()) {
                continue;
            }
            if (BRIEFING_OPTIONS.contains(arg) && hasValue) {
                briefing = args[++i];
            } else if (MAX_STEPS_OPTIONS.contains(arg) && hasValue) {
                maxSteps = stepBudget(args[++i], maxSteps);
            } else {
                sortArgument(arg, tasks, refused);
            }
        }
        return new WorkersInvocation(tasks, refused, briefing, maxSteps);
    }

    /**
     * What is wrong with the number of tasks, if anything.
     *
     * @param maxWorkers how many workers one run may have
     * @return why no run can start with these tasks, or empty when the count is fine
     */
    Optional<String> taskCountProblem(int maxWorkers) {
        if (tasks.isEmpty()) {
            return Optional.of("Give each worker a task, quoted: "
                               + "workers \"review retries\" \"review the UI\"");
        }
        if (tasks.size() > maxWorkers) {
            return Optional.of("At most " + maxWorkers + " workers per run; " + tasks.size()
                               + " were asked for.");
        }
        return Optional.empty();
    }

    /**
     * @return one task per worker, numbered from 1, each with the shared briefing
     */
    List<WorkerTask> workerTasks() {
        List<WorkerTask> made = new ArrayList<>(tasks.size());
        for (int i = 0; i < tasks.size(); i++) {
            made.add(new WorkerTask(i + 1, tasks.get(i), briefing));
        }
        return made;
    }

    /**
     * The step budget a value asks for.
     *
     * @param value   the text given after the option
     * @param current the budget in force before it
     * @return the value when it is a positive number; otherwise the budget in force, rather than
     *         failing a run over a malformed budget
     */
    private static int stepBudget(String value, int current) {
        try {
            int asked = Integer.parseInt(value.trim());
            return asked > 0 ? asked : current;
        } catch (NumberFormatException malformed) {
            return current;
        }
    }

    /** Adds an argument that is not an option with its value to the tasks or to the refusals. */
    private static void sortArgument(String arg, List<String> tasks, List<String> refused) {
        if (TAKES_A_VALUE.contains(arg)) {
            refused.add(arg + " needs a value after it.");
        } else if (arg.startsWith("-")) {
            // An unrecognised option is refused rather than taken as a task: a mistyped
            // --brief would start one agent on the typo and another on the briefing text that
            // follows it, both at the provider's price.
            refused.add("There is no " + arg + " option for workers.");
        } else {
            tasks.add(arg);
        }
    }
}
