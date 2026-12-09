package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.agents.WorkerResult;
import com.eonmux.cadetcoder.agents.WorkerRun;
import com.eonmux.cadetcoder.agents.WorkerTask;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.resume.ResumeScope;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs several agents at once over one shared briefing, each on a task of its own.
 *
 * <h2>What this is for</h2>
 *
 * <p>Some questions are wide rather than deep: review this change for correctness, for security, and
 * for test coverage; or search four subsystems for the same defect. One agent answers those in
 * sequence, carrying every earlier answer in its context and getting slower and less focused as it
 * goes. Several agents answer them independently, each with the whole briefing and none of the
 * others' output.</p>
 *
 * <h2>Why every worker gets the same briefing</h2>
 *
 * <p>Because the alternative is worse in both directions. Give workers different context and their
 * findings cannot be compared — a disagreement might be a real conflict or might be two agents
 * looking at different things. Give them each other's output and they converge on whatever the first
 * one said, which is the failure this is meant to avoid.</p>
 *
 * <p>Thread-safety: one invocation runs at a time on the thread that called it. The interruption
 * context is the one field another thread writes, and it is volatile so the running invocation sees
 * a stop as soon as it is asked for.</p>
 */
@picocli.CommandLine.Command (name = "workers", description = "Run several agents at once, each on its own task")
public final class WorkersCommand implements CommandRegistry.InterruptibleCommand {

    /** The arguments that ask for the usage instead of starting anything. */
    private static final Set<String> HELP = Set.of("-h", "--help");

    /** The words `workers` answers to. A first argument that is one of these is never a task. */
    private static final Set<String> VERBS = Set.of("list", "show", "status", "wait", "stop", "start");

    /** How many alternatives a mistyped verb is offered. */
    private static final int SUGGESTIONS_SHOWN = 3;

    /**
     * Set by the shell so F2 and Ctrl+C reach a run.
     *
     * <p>Interruptible on purpose: a worker run is the longest thing this tool starts — several
     * agentic loops at once — and a command the shell cannot interrupt has to be waited out or the
     * session killed. The pool's threads are daemons, so an abandoned run would not block exit, but
     * it would keep spending the user's tokens after they asked it to stop.</p>
     */
    private volatile CommandRegistry.InterruptionContext interruptionContext;

    /** What each worker runs its task with. */
    private final WorkerPool.WorkerRunner runner;
    /** Runs the workers, as many at a time as the performance settings allow. */
    private final WorkerPool              pool;
    /** The run's session, which an interrupted run saves where it stopped into. */
    private final Supplier<SessionStore>  sessions;
    /** The session's background work: the workers run that is current, and what a stop records. */
    private final BackgroundWork          background;

    /**
     * @param runner   what each worker runs its task with
     * @param pool     runs the workers, as many at a time as the performance settings allow
     * @param sessions   the run's session, which an interrupted run saves where it stopped into
     * @param background the session's background work: the workers run that is current, and the
     *                   jobs and timers a stopped run records
     */
    public WorkersCommand(WorkerPool.WorkerRunner runner, WorkerPool pool,
                          Supplier<SessionStore> sessions, BackgroundWork background) {
        this.runner     = Objects.requireNonNull(runner, "runner");
        this.pool       = Objects.requireNonNull(pool, "pool");
        this.sessions   = Objects.requireNonNull(sessions, "sessions");
        this.background = Objects.requireNonNull(background, "background");
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /** @return whether the user has asked for the run to stop */
    private boolean interrupted() {
        return (interruptionContext != null && interruptionContext.isInterrupted())
               || Thread.currentThread().isInterrupted();
    }

    @Override
    public int execute(String[] args) {
        if (args == null || args.length == 0) {
            return control().list();
        }
        String first = args[0].toLowerCase(Locale.ROOT);
        if (HELP.contains(first)) {
            // Asked before anything is started. Every unrecognised argument here is a task, so
            // without this the first thing anyone types at an unfamiliar command started an
            // agent whose task was the word "--help" and billed a model call for it.
            OutputFormatter.println(CommandUsage.render(getUsage()));
            return 0;
        }
        if (VERBS.contains(first)) {
            return runVerb(first, args);
        }
        List<String> meant = verbsResembling(args[0]);
        return meant.isEmpty() ? startAndWait(args) : refuseMistypedVerb(args[0], meant);
    }

    /** Runs one of {@link #VERBS}. */
    private int runVerb(String verb, String[] args) {
        return switch (verb) {
            case "list" -> control().list();
            case "show" -> control().show(args);
            case "status" -> control().status();
            case "wait" -> control().waitFor(args);
            case "stop" -> control().stop();
            default -> startInBackground(Arrays.copyOfRange(args, 1, args.length));
        };
    }

    /** @return the verbs that act on a run already started */
    private WorkerRunControl control() {
        return new WorkerRunControl(CommandUsage.render(getUsage()), background.workers());
    }

    /**
     * The verbs a first argument looks like a misspelling of.
     *
     * <h2>Why a typo here cannot be allowed through</h2>
     *
     * <p>Every unrecognised first argument is a task, so {@code workers staus} did not report a
     * mistyped {@code status}: it started an agent whose task was the word "staus", against the
     * user's provider, at the user's expense, and answered a question about what the workers were
     * doing by doing something else entirely. The registry refuses {@code /raed pom.xml} for exactly
     * this reason -- a typo must not become a billed round trip -- and this is the same mistake one
     * level down.</p>
     *
     * <h2>Why only a single bare word</h2>
     *
     * <p>A task is a sentence, and a sentence contains a space; {@code workers "stop the leak"} is
     * a task that begins with a verb's name and must still run. One word is not a task anybody
     * means -- an agent cannot act on it -- so it is the only shape where a suggestion is worth
     * more than obedience. A one-word task can still be insisted upon: {@code workers start <word>}
     * names the verb explicitly and never reaches this test.</p>
     *
     * @param firstArgument the first argument given to {@code workers}
     * @return the verbs it resembles, closest first; empty when it is a task rather than a typo
     */
    static List<String> verbsResembling(String firstArgument) {
        if (firstArgument == null) {
            return List.of();
        }
        String word = firstArgument.trim().toLowerCase(Locale.ROOT);
        if (word.isEmpty() || word.chars().anyMatch(Character::isWhitespace) || VERBS.contains(word)) {
            return List.of();
        }
        return InputRouter.suggest(word, VERBS, SUGGESTIONS_SHOWN);
    }

    /** Reports a first argument that reads as a mistyped verb, having started nothing. */
    private int refuseMistypedVerb(String asked, List<String> meant) {
        OutputFormatter.printError("There is no `" + CommandUsage.prefix() + "workers " + asked + "`.");
        OutputFormatter.printInfo("Did you mean: " + String.join(", ", meant) + "?");
        OutputFormatter.printInfo("A task is a sentence, quoted: "
                                  + CommandUsage.prefix() + "workers \"review the retry logic\"");
        OutputFormatter.printInfo("To run that one word as a task anyway: "
                                  + CommandUsage.prefix() + "workers start \"" + asked + "\"");
        return 1;
    }

    /**
     * Starts one worker per task, reports each as it finishes, and waits for all of them.
     *
     * @param args the tasks and options
     * @return the exit code
     */
    private int startAndWait(String[] args) {
        WorkersInvocation invocation = WorkersInvocation.parse(args);
        if (refusesToStart(invocation)) {
            return 1;
        }
        List<WorkerTask> tasks = announce(invocation);
        try (ResumeScope scope = ResumeScope.open(sessions.get(), background)) {
            WorkerRun run = launch(tasks, invocation.maxSteps(), WorkerResultReport::printWorker);
            return awaitAll(run, List.of(), new InterruptedRun(args, scope));
        }
    }

    /**
     * Starts one worker per task and returns at once, leaving them to run in the background.
     *
     * @param args the tasks and options
     * @return the exit code
     */
    private int startInBackground(String[] args) {
        WorkersInvocation invocation = WorkersInvocation.parse(args);
        if (refusesToStart(invocation)) {
            return 1;
        }
        List<WorkerTask> tasks = announce(invocation);
        // Opened so that a run open around this one, if any, notes the workers and stops them when
        // it is interrupted. Nothing here waits, so nothing here saves a point of its own.
        try (ResumeScope unusedAfterLaunch = ResumeScope.open(sessions.get(), background)) {
            launch(tasks, invocation.maxSteps(), null);
            OutputFormatter.printInfo("Started. They run in the background: `workers status` to"
                                      + " see how far along they are, `workers wait` to block"
                                      + " until they finish, `workers stop` to end them.");
            return 0;
        }
    }

    /**
     * Whether a run cannot start now, having printed why.
     *
     * @param invocation the run asked for
     * @return true when nothing may be started
     */
    private boolean refusesToStart(WorkersInvocation invocation) {
        if (WorkerPool.insideWorker()) {
            OutputFormatter.printError("A worker cannot start more workers.");
            return true;
        }
        Optional<WorkerRun> already = background.workers().active();
        if (already.isPresent()) {
            // Refused rather than queued. A second run would double the agents pointed at one
            // provider, and would make every later question about "the workers" ambiguous.
            WorkerRun run = already.get();
            OutputFormatter.printError("Workers are already running: " + run.finishedCount()
                                       + " of " + run.total() + " finished.");
            OutputFormatter.printInfo("Use `workers wait` to let them finish, or `workers stop` to"
                                      + " end them, then start again.");
            return true;
        }
        return refusesInvocation(invocation);
    }

    /**
     * Whether the arguments do not describe a run that can start, having printed why.
     *
     * @param invocation the run asked for
     * @return true when the arguments are refused
     */
    private boolean refusesInvocation(WorkersInvocation invocation) {
        if (!invocation.refused().isEmpty()) {
            // Reported before anything starts: every one of these would otherwise have been a task,
            // and a worker run is the most expensive thing this tool begins.
            for (String refusal : invocation.refused()) {
                OutputFormatter.printError(refusal);
            }
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
            return true;
        }
        Optional<String> problem = invocation.taskCountProblem(WorkerPool.MAX_WORKERS);
        problem.ifPresent(OutputFormatter::printError);
        return problem.isPresent();
    }

    /**
     * Makes one task per worker and prints what is about to run.
     *
     * @param invocation the run asked for
     * @return the workers' tasks, numbered from 1
     */
    private List<WorkerTask> announce(WorkersInvocation invocation) {
        List<WorkerTask> tasks = invocation.workerTasks();
        OutputFormatter.printHeader(tasks.size() + " workers");
        OutputFormatter.printInfo("Running " + pool.concurrency() + " at a time"
                                  + (invocation.briefing().isEmpty() ? "" : ", over a shared briefing")
                                  + ". Each worker reports below as it finishes.");
        for (WorkerTask task : tasks) {
            OutputFormatter.printInfo("  " + task.name() + "  " + task.label());
        }
        return tasks;
    }

    /**
     * Starts the workers and records the run as the active one.
     *
     * @param tasks    one task per worker
     * @param maxSteps the per-worker step budget
     * @param progress told of each worker as it finishes, or null to tell nobody
     * @return the run
     */
    private WorkerRun launch(List<WorkerTask> tasks, int maxSteps, Consumer<WorkerResult> progress) {
        WorkerRun run = pool.start(tasks, maxSteps, progress, runner);
        background.workers().setActive(run);
        ResumeScope.workersStarted(run);
        return run;
    }

    /** Where an interrupted run saves its resume point: the command's arguments and its scope. */
    private record InterruptedRun(String[] arguments, ResumeScope scope) {
    }

    /**
     * Waits for a run's workers, and stops them when the user interrupts.
     *
     * <p>The workers are stopped with the command. Left running, they spend model requests on a
     * run the user stopped, and nothing reports what they did. Which of them
     * finished is saved as the session's resume point, so {@code resume} runs only the others.</p>
     *
     * @param run      the run
     * @param kept     what finished in an earlier, interrupted run of the same tasks
     * @param stopping where the resume point is saved if the user interrupts
     * @return the exit code
     */
    private int awaitAll(WorkerRun run, List<WorkerResult> kept, InterruptedRun stopping) {
        run.await(0);
        List<WorkerResult> results = run.results();
        if (interrupted()) {
            return stopInterruptedRun(run, kept, results, stopping);
        }
        List<WorkerResult> all = new ArrayList<>(kept);
        all.addAll(results);
        all.sort(Comparator.comparingInt(result -> result.task().index()));
        if (!kept.isEmpty()) {
            // One record of the whole run, so `workers show <n>` reaches the kept workers too.
            background.workers().setActive(WorkerRun.finished(all));
        }
        return WorkerResultReport.printSummary(all, kept.size() + run.total(), run.elapsedMillis());
    }

    /**
     * Stops what is still running of an interrupted run and saves which workers finished.
     *
     * @param run      the run
     * @param kept     what finished in an earlier, interrupted run of the same tasks
     * @param results  what finished in this run
     * @param stopping where the resume point is saved
     * @return {@link ExitCode#INTERRUPTED}
     */
    private int stopInterruptedRun(WorkerRun run, List<WorkerResult> kept,
                                   List<WorkerResult> results, InterruptedRun stopping) {
        run.cancel();
        List<ResumePoint.Worker> finished = new ArrayList<>();
        for (WorkerResult result : kept) {
            finished.add(new ResumePoint.Worker(result.task().index(), result.task().task(),
                                                result.status().name(), result.output()));
        }
        // Counted against what was STARTED, and counting every worker that reached an ending
        // however it ended. `results` holds only the workers that finished -- the coordinator
        // stops recording once the run is cancelled -- so "N of results.size()" compared the
        // finished against themselves.
        OutputFormatter.printWarning("Worker run stopped; " + (kept.size() + results.size())
                                     + " of " + (kept.size() + run.total())
                                     + " had finished.");
        stopping.scope().stopped(ResumePoint.workers(Arrays.asList(stopping.arguments()), finished,
                                                     sessions.get().clock()));
        return ExitCode.INTERRUPTED;
    }

    /**
     * Runs again the tasks of an interrupted workers run that did not finish.
     *
     * <p>A worker that finished keeps its result, and is reported with the new ones. A worker that
     * was stopped part-way starts its task again, told what it printed before it was stopped. The
     * caller checks first that no other workers run; see {@link ResumeCommand}.</p>
     *
     * @param workers   how far each worker got
     * @param arguments the command's arguments as it was started with them
     * @param briefing  what else each worker is told about the interrupt, or empty
     * @return the exit code
     */
    public int resume(List<ResumePoint.Worker> workers, List<String> arguments, String briefing) {
        WorkersInvocation invocation = WorkersInvocation.parse(arguments.toArray(new String[0]));
        ResumedWorkers    resumed    = ResumedWorkers.from(workers, invocation.briefing(), briefing);
        WorkerResultReport.printResumption(resumed, workers.size());
        if (resumed.tasks().isEmpty()) {
            return WorkerResultReport.printSummary(resumed.kept(), resumed.kept().size(), 0);
        }
        try (ResumeScope scope = ResumeScope.open(sessions.get(), background)) {
            WorkerRun run = launch(resumed.tasks(), invocation.maxSteps(),
                                   WorkerResultReport::printWorker);
            return awaitAll(run, resumed.kept(),
                            new InterruptedRun(arguments.toArray(new String[0]), scope));
        }
    }

    @Override
    public String getUsage() {
        return "workers \"<task>\" \"<task>\" [...] [-b <briefing>] [-m <steps>]\n"
               + "  Start them and wait; every result comes back together.\n"
               + "workers start \"<task>\" [...]    start them and return immediately\n"
               + "workers status                  how far along the running workers are\n"
               + "workers wait [<seconds>]        block until they finish\n"
               + "workers stop                    end them, keeping what finished\n"
               + "workers list                    summary of the last run\n"
               + "workers show <n>                one worker's output in full";
    }
}
