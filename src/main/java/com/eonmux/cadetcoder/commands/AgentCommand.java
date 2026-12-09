package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.agents.WorkerTask;
import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.harness.run.RunOutcome;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.harness.run.RunRequest;
import com.eonmux.cadetcoder.resume.ResumeScope;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;
import picocli.CommandLine.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The {@code agent} command: runs a task under the agent harness, or under the classic loop when
 * {@code --classic} asks for it.
 *
 * <p>The model, the project index and the harness it runs under all come in through its
 * settings and constructor, so a test stands in for any of them without subclassing it.
 * Not thread-safe: one instance runs one task at a time, on the thread the registry gives it; the
 * nesting guard is per thread so that workers on other threads each run their own.</p>
 */
@Command (name = "agent", description = "Launch an AI agent for complex multi-step tasks")
public final class AgentCommand extends LoggingCommandSupport implements IterativeCommand, CommandRegistry.InterruptibleCommand, Callable<Integer> {

    @Parameters (index = "0..*", description = "The task description for the agent")
    private String[] taskParts;

    @Option (names = {"-t", "--timeout"},
            description = "Stop after this many seconds (default: no time limit)")
    private Integer timeout = AgentOptions.UNLIMITED;

    @Option (names = {"-m", "--max-steps"},
            description = "Stop after this many steps (default: no step limit)")
    private Integer maxSteps = AgentOptions.UNLIMITED;

    @Option (names = {"-v", "--verbose"}, description = "Show detailed agent reasoning")
    private boolean verbose;

    @Option (names = {"-c", "--check"},
            description = "A command that leaves with 0 when the task is done")
    private String check;

    @Option (names = {"--classic"},
            description = "Run under the classic loop instead of the harness")
    private boolean classic;

    private final CommandRegistry commandRegistry;

    /**
     * Nesting depth of running agents, and the maximum permitted (1 = no nesting).
     *
     * <p>Per-thread context, not shared state: the depth is the calling thread's own, raised and
     * lowered by the agents that run on it.</p>
     */
    private static final ThreadLocal<Integer> AGENT_DEPTH     = ThreadLocal.withInitial(() -> 0);
    private static final int                   MAX_AGENT_DEPTH = 1;
    private CommandRegistry.InterruptionContext interruptionContext;

    /** The interrupted run this run carries on; set only while {@link #resume} runs it. */
    private AgentResumption resumption = AgentResumption.NONE;

    /** The settings each run is held to, under the harness and under the classic loop alike. */
    private final HarnessSettings      settings;
    /** What a run under the harness is put to. */
    private final AgentHarness         harness;
    private final AgentCompletionCheck completion;
    private final AgentSteps           steps;

    /**
     * @param registry the commands the run acts through: the session's own for an agent the person
     *                 starts, a registry of its own for a worker's
     * @param settings the settings each run is held to
     * @param harness  what a run under the harness is put to
     */
    public AgentCommand(CommandRegistry registry, HarnessSettings settings, AgentHarness harness) {
        this.commandRegistry = Objects.requireNonNull(registry, "registry");
        this.settings        = Objects.requireNonNull(settings, "settings");
        this.harness         = Objects.requireNonNull(harness, "harness");
        this.completion      = new AgentCompletionCheck(this, settings.ai(),
                                                        settings.background().jobs());
        this.steps           = new AgentSteps(this);
    }

    /**
     * Puts one request to the harness.
     *
     * @param request      what the run is asked to do, and what it is allowed
     * @param verbosity    how much of the run the terminal shows
     * @param conversation where the messages the person sends while the run goes on come from
     * @param recordKept   told where the run keeps its record, before the run starts
     * @return what the run came to, and where its record is
     */
    RunOutcome underTheHarness(RunRequest request, AgentHarness.Verbosity verbosity,
                               QueuedMessages.Conversation conversation,
                               Consumer<RunRecord> recordKept) {
        return harness.run(request, new AgentHarness.Binding(registry(), settings, verbosity,
                                                             conversation, recordKept));
    }

    /**
     * The real worker body: runs each task in an agent of its own.
     *
     * @param agents makes a new agent, with commands of its own, so no two workers share run state
     * @return the worker body
     */
    public static WorkerPool.WorkerRunner workerRunner(Supplier<AgentCommand> agents) {
        Objects.requireNonNull(agents, "agents");
        return (task, maxSteps) -> agents.get().execute(workerArguments(task, maxSteps));
    }

    /**
     * The argv one worker's agent is started with.
     *
     * <p>{@code -y} states that the user already consented: they asked for these workers, by name
     * and by task. The agent's own "shall I proceed?" is written for someone typing {@code agent} at
     * a shell, and a worker has nobody to ask -- its copy of the question goes into its own
     * collected output, where it is never seen. Left to answer that itself, a worker took the safe
     * default for an unanswerable confirmation, which is "no", and cancelled before doing anything.</p>
     */
    private static String[] workerArguments(WorkerTask task, int maxSteps) {
        if (maxSteps > 0) {
            return new String[]{task.prompt(), "-y", "-m", Integer.toString(maxSteps)};
        }
        return new String[]{task.prompt(), "-y"};
    }

    /** @return the commands this run acts through */
    CommandRegistry registry() {
        return commandRegistry;
    }

    /** @return the settings each run is held to */
    HarnessSettings settings() {
        return settings;
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Override
    public boolean shouldInterrupt() {
        return CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext);
    }

    /**
     * Takes the step the context is at; see {@link AgentSteps}.
     *
     * @param args        the invocation
     * @param context     the run's context
     * @param llmResponse what the person answered, or {@code null}
     * @return what the step came to
     */
    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        return steps.take(args, context, llmResponse);
    }

    /**
     * Whether this claim of completion is sent back to be checked rather than believed; see
     * {@link AgentCompletionCheck}.
     *
     * @param state   the run so far, for the task as it was originally given
     * @param context the run's context, which carries the count and the correction
     * @param claim   what the model said when it declared the work finished
     * @return {@code true} if the run goes on, {@code false} to accept the claim
     */
    boolean questionedCompletion(AgentState state, Map<String, Object> context, String claim) {
        return completion.questioned(state, context, claim);
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (args.length == 0) {
            return "The user wants to launch an AI agent but didn't specify what task to complete. What should the agent do?";
        }
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        return true;
    }

    @Override
    public Integer call() {
        return execute(invocation().toArray(new String[0]));
    }

    /** The options picocli bound, as the argument vector {@link AgentOptions} reads. */
    private List<String> invocation() {
        List<String> args = new ArrayList<>();
        if (taskParts != null) {
            Collections.addAll(args, taskParts);
        }
        addIfLimited(args, "-t", timeout);
        addIfLimited(args, "-m", maxSteps);
        if (verbose) {
            args.add("-v");
        }
        if (check != null && !check.isBlank()) {
            args.add("-c");
            args.add(check);
        }
        if (classic) {
            args.add("--classic");
        }
        return args;
    }

    /** Adds a budget option, unless the budget is the unlimited default. */
    private static void addIfLimited(List<String> args, String option, Integer limit) {
        if (limit != null && limit > AgentOptions.UNLIMITED) {
            args.add(option);
            args.add(limit.toString());
        }
    }

    /**
     * Renders a step budget for humans and for the model's system prompt.
     *
     * @param maxSteps the budget, or {@link AgentOptions#UNLIMITED}
     * @return {@code "as many steps as needed"} when unlimited, otherwise {@code "up to N steps"}
     */
    static String describeStepBudget(int maxSteps) {
        return maxSteps > AgentOptions.UNLIMITED ? "up to " + maxSteps + " steps" : "as many steps as needed";
    }

    /**
     * Runs the agent, refusing to nest one inside another.
     *
     * <p>The depth guard bounds nested agent launches across ANY indirect path: the per-command verb
     * guard only blocks the literal "agent" and "chat" verbs, but agent, then an unknown verb, then
     * the registry's chat fallback, then agent again could still nest without bound. The whole
     * dispatch chain runs on one thread, so a thread-local depth catches every nested run however
     * it was reached.</p>
     */
    @Override
    public int execute(String[] args) {
        int depth = AGENT_DEPTH.get();
        if (depth >= MAX_AGENT_DEPTH) {
            OutputFormatter.printWarning("Refusing to launch a nested agent (recursion-depth guard).");
            return 1;
        }
        AGENT_DEPTH.set(depth + 1);
        // A run that throws is reported by the registry it was dispatched from; its log still ends.
        int result = 1;
        try {
            startCommandLogging("agent", args);
            logStep("Initializing AI agent execution");
            result = executeConfigured(args);
            return result;
        } finally {
            completeCommandLogging(result);
            AGENT_DEPTH.set(depth);
        }
    }

    /**
     * Runs an invocation that asked for something, and files it to be resumed when it was cut
     * short. The invocation is read here only to say what it asked for and to refuse one that asks
     * for nothing; the run itself is configured from the same vector, by the same parser, in the
     * step that builds the run context -- so the vector is passed on whole.
     */
    private int executeConfigured(String[] args) {
        AgentOptions options = AgentOptions.parse(args);
        options.warnings().forEach(OutputFormatter::printWarning);
        if (options.task().length == 0) {
            logErrorQuietly("execute", "No task description provided");
            OutputFormatter.printError("No task description provided");
            return 1;
        }
        logStep("Starting iterative agent execution");
        logStep("Agent configuration", String.format("Steps: %s, Timeout: %s, Verbose: %b",
            describeStepBudget(options.maxSteps()),
            options.timeoutSeconds() > AgentOptions.UNLIMITED ? options.timeoutSeconds() + "s" : "no limit",
            options.verbose()));
        return executeIteratively(args);
    }

    /** Runs under the executor; a run cut off from the model is worth carrying on only when it did something. */
    private int executeIteratively(String[] args) {
        IterativeExecutor executor = new IterativeExecutor(settings.conversation());
        try (ResumeScope scope = ResumeScope.open(settings.conversation().session().store(),
                                                  settings.background())) {
            int               result = executor.execute(this, args);
            ResumePoint.Agent done   = resumption.progress(executor.contextAtEnd());
            if (result == ExitCode.INTERRUPTED
                || result == ExitCode.UNREACHABLE && done.didSomething()) {
                scope.stopped(ResumePoint.agent(Arrays.asList(args), done,
                                                settings.conversation().clock()));
            }
            return result;
        }
    }

    /**
     * Carries on an interrupted agent, with the options it was started with.
     *
     * <p>The task is what the run was asked for, followed by what the interrupted run did; see
     * {@link AgentResumeNote}. The run is not confirmed again: it was when it was first started,
     * and the resume asked for it once more.</p>
     *
     * @param agent     what the interrupted run left
     * @param arguments its arguments as it was started with them
     * @param briefing  what else the run is told about the interrupt, or empty
     * @return the exit code
     */
    public int resume(ResumePoint.Agent agent, List<String> arguments, String briefing) {
        resumption = AgentResumption.of(agent, briefing);
        try {
            return execute(arguments.toArray(new String[0]));
        } finally {
            resumption = AgentResumption.NONE;
        }
    }

    /** @return the interrupted run this run carries on, or {@link AgentResumption#NONE} */
    AgentResumption resumption() {
        return resumption;
    }

    @Override
    public String getUsage() {
        return "agent <task_description> [options]\n"
             + "  -t, --timeout <seconds>  Give up after this long\n"
             + "  -m, --max-steps <num>    Stop after this many steps\n"
             + "  -c, --check <command>    A command that leaves with 0 once the task is done\n"
             + "  -v, --verbose            Show each step in full\n"
             + "  -y, --yes                Skip the \"shall I proceed?\" confirmation\n"
             + "      --classic            Run under the classic loop, which keeps no record\n"
             + "  By default the agent runs as many steps and for as long as the task needs.\n"
             + "  It stops when the task completes, when it fails, or when it runs out of what\n"
             + "  it was allowed. Use -m/-t only to impose your own budget.\n"
             + "  Without -c the run ends when the agent says it is done; with it, the check is\n"
             + "  run after every action and its exit code is what \"done\" means.\n"
             + "  Every run writes what really happened to a record of its own, and ends by\n"
             + "  saying where it is and what to type to read it back.";
    }

    /** @return what puts the classic loop's requests to the model */
    CompletionService completions() {
        return settings.conversation().model().completions();
    }

    /**
     * The project index the classic loop's prompts are searched from.
     *
     * @return the index
     * @throws UncheckedIOException when the index cannot be opened
     */
    ContextEngine getContextEngine() {
        try {
            return settings.project().index().open();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to get ContextEngine instance", e);
        }
    }

}
