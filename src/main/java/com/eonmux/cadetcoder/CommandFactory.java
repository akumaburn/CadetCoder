package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.PromptSettings;
import com.eonmux.cadetcoder.ai.SafetyCheck;
import com.eonmux.cadetcoder.auth.CopilotSignIn;
import com.eonmux.cadetcoder.auth.HttpCopilotTransport;
import com.eonmux.cadetcoder.commands.ActionRules;
import com.eonmux.cadetcoder.commands.AgentCommand;
import com.eonmux.cadetcoder.commands.AgentHarness;
import com.eonmux.cadetcoder.commands.AnalyzeCommand;
import com.eonmux.cadetcoder.commands.AutoCommit;
import com.eonmux.cadetcoder.commands.BashCommand;
import com.eonmux.cadetcoder.commands.ChatCommand;
import com.eonmux.cadetcoder.commands.ClearCommand;
import com.eonmux.cadetcoder.commands.CommandRegistry.Command;
import com.eonmux.cadetcoder.commands.CommandRegistry;
import com.eonmux.cadetcoder.commands.CommandRegistryFactory;
import com.eonmux.cadetcoder.commands.CommitCommand;
import com.eonmux.cadetcoder.commands.CompactCommand;
import com.eonmux.cadetcoder.commands.ConfigCommand;
import com.eonmux.cadetcoder.commands.ContextCommand;
import com.eonmux.cadetcoder.commands.ConversationSession;
import com.eonmux.cadetcoder.commands.ConversationSettings;
import com.eonmux.cadetcoder.commands.CopilotCommand;
import com.eonmux.cadetcoder.commands.DiffCommand;
import com.eonmux.cadetcoder.commands.EditCommand;
import com.eonmux.cadetcoder.commands.ExecuteCommand;
import com.eonmux.cadetcoder.commands.ExplainCommand;
import com.eonmux.cadetcoder.commands.FileAccess;
import com.eonmux.cadetcoder.commands.GlobCommand;
import com.eonmux.cadetcoder.commands.GrepCommand;
import com.eonmux.cadetcoder.commands.HarnessSettings;
import com.eonmux.cadetcoder.commands.HelpCommand;
import com.eonmux.cadetcoder.commands.IndexCommand;
import com.eonmux.cadetcoder.commands.InteractiveShell;
import com.eonmux.cadetcoder.commands.JobCommand;
import com.eonmux.cadetcoder.commands.LSCommand;
import com.eonmux.cadetcoder.commands.LoginCommand;
import com.eonmux.cadetcoder.commands.LoopCommand;
import com.eonmux.cadetcoder.commands.LoopFreshCommand;
import com.eonmux.cadetcoder.commands.ModelsCommand;
import com.eonmux.cadetcoder.commands.MultiEditCommand;
import com.eonmux.cadetcoder.commands.MultiReadCommand;
import com.eonmux.cadetcoder.commands.NotebookEditCommand;
import com.eonmux.cadetcoder.commands.NotebookReadCommand;
import com.eonmux.cadetcoder.commands.PatchCommand;
import com.eonmux.cadetcoder.commands.PermissionsCommand;
import com.eonmux.cadetcoder.commands.PlanModeCommand;
import com.eonmux.cadetcoder.commands.PromptCommand;
import com.eonmux.cadetcoder.commands.ProviderSettings;
import com.eonmux.cadetcoder.commands.PushCommand;
import com.eonmux.cadetcoder.commands.QuitCommand;
import com.eonmux.cadetcoder.commands.ReadBeforeEdit;
import com.eonmux.cadetcoder.commands.ReadCommand;
import com.eonmux.cadetcoder.commands.RefactorCommand;
import com.eonmux.cadetcoder.commands.ResumableRuns;
import com.eonmux.cadetcoder.commands.ResumeCommand;
import com.eonmux.cadetcoder.commands.RunsCommand;
import com.eonmux.cadetcoder.commands.SearchCommand;
import com.eonmux.cadetcoder.commands.SessionCommand;
import com.eonmux.cadetcoder.commands.SessionFiles;
import com.eonmux.cadetcoder.commands.ShellCommand;
import com.eonmux.cadetcoder.commands.ShellSettings;
import com.eonmux.cadetcoder.commands.StatCommand;
import com.eonmux.cadetcoder.commands.SuggestCommand;
import com.eonmux.cadetcoder.commands.TaskSettings;
import com.eonmux.cadetcoder.commands.ThemeCommand;
import com.eonmux.cadetcoder.commands.TimerCommand;
import com.eonmux.cadetcoder.commands.TodoReadCommand;
import com.eonmux.cadetcoder.commands.TodoWriteCommand;
import com.eonmux.cadetcoder.commands.UberModeCommand;
import com.eonmux.cadetcoder.commands.UndoCommand;
import com.eonmux.cadetcoder.commands.UpdateCommand;
import com.eonmux.cadetcoder.commands.WebFetchCommand;
import com.eonmux.cadetcoder.commands.WebSearchCommand;
import com.eonmux.cadetcoder.commands.WorkersCommand;
import com.eonmux.cadetcoder.commands.WriteCommand;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.context.ProjectKnowledge;
import com.eonmux.cadetcoder.harness.cadet.StandardHarness;
import com.eonmux.cadetcoder.session.ResumePoint;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Builds every command with what it needs, and the registries that hold them.
 *
 * <p>Every command the program has is constructed here, in the group the reference lists it under
 * (see {@code HelpContent}), and a command not constructed here does not exist. Each registry holds
 * new instances of all of them, because a command keeps the state of the run it is in. A command
 * that dispatches others is given the registry it is in.</p>
 *
 * <p>Wiring code: {@link Main} builds one per run of the program, over that run's services, once
 * the command line has been applied to them. Thread-safe: it holds only the services and settings
 * built from them, and every registry it makes is new.</p>
 */
public final class CommandFactory implements CommandRegistryFactory {

    private final Services             services;
    private final Configuration        settings;
    private final ModelAccess          model;
    private final ConversationSession  session;
    private final ConversationSettings conversation;
    private final ActionRules          rules;
    private final HarnessSettings      harness;
    private final AgentHarness         agentHarness = new StandardHarness();
    private final PromptSettings       prompts;
    private final TaskSettings         tasks;
    private final ShellSettings        shell;
    private final ProviderSettings     providers;
    private final SafetyCheck          safetyCheck;
    private final AutoCommit           autoCommit;

    /** @param services the services of this run of the program, which the commands are given */
    public CommandFactory(Services services) {
        this.services     = Objects.requireNonNull(services, "services");
        this.settings     = services.settings();
        this.model        = services.model();
        this.session      = new ConversationSession(services.session(), services.queued(),
                                                    services.requests(), services.background());
        this.conversation = new ConversationSettings(model, settings.getCompaction(),
                                                     services.permissions(), session,
                                                     services.clock(), services.ticker());
        this.rules        = actionRules(services);
        ProjectKnowledge project = new ProjectKnowledge(services.projectContext(),
                                                        services.repositoryContext(), services.index());
        this.harness      = new HarnessSettings(conversation, rules, project);
        this.prompts      = new PromptSettings(model, settings.getContext(), project);
        this.tasks        = new TaskSettings(conversation, services.safeguards(), services.treeWalk(),
                                             services.failures());
        this.shell        = new ShellSettings(services.baseDir(), services.themes(),
                                              services.safeguards(), model, services.background());
        this.providers    = new ProviderSettings(services.config(), session.sessionId(),
                                                 services.directory(), model.completions());
        this.safetyCheck  = new SafetyCheck(model.completions(), new SafetyCheck.Evidence(
                services.safeguards().rules(), services.requests()));
        this.autoCommit   = new AutoCommit(settings.getGit(), services.repository(), services.clock());
    }

    /**
     * What every action a model asks for is checked against and carried out with.
     *
     * @param services the services of this run of the program
     * @return the file rules, the tree walk, a worker pool of the run's own and the files found
     */
    private static ActionRules actionRules(Services services) {
        WorkerPool workers = new WorkerPool(services.settings().getPerformance(),
                                            services.background()::scopeEnded, services.ticker());
        return new ActionRules(services.safeguards(), services.treeWalk(), workers,
                               services.foundFiles());
    }

    /**
     * Makes a registry and registers a new instance of every command in it, each under the name it
     * declares.
     *
     * @return the registry
     * @throws IllegalStateException when two commands declare the same name, which would leave one
     *                               of them unreachable
     */
    @Override
    public CommandRegistry newRegistry() {
        CommandRegistry registry = new CommandRegistry(services.failures(), services.queued(),
                                                       services.ticker());
        for (Command command : commandsFor(registry)) {
            Command replaced = registry.register(command);
            if (replaced != null) {
                throw new IllegalStateException(replaced.getClass().getSimpleName() + " and "
                        + command.getClass().getSimpleName() + " are registered under one name");
            }
        }
        return registry;
    }

    /** @return a new interactive shell, dispatching through a registry of its own */
    public InteractiveShell newShell() {
        return new InteractiveShell(newRegistry(), shell, session);
    }

    /**
     * What each worker runs its task in: an agent with a registry of its own, so no two workers,
     * and no worker and the session, share a command's run state.
     *
     * @return the worker body the {@code workers} command is built with
     */
    public WorkerPool.WorkerRunner workerRunner() {
        return AgentCommand.workerRunner(() -> new AgentCommand(newRegistry(), harness, agentHarness));
    }

    /** Every command, each one that dispatches others bound to {@code registry}. */
    private List<Command> commandsFor(CommandRegistry registry) {
        List<Command> all = new ArrayList<>(askingTheAi(registry));
        all.addAll(readingAndWritingFiles());
        all.addAll(findingThings());
        all.addAll(understandingCode());
        all.addAll(runningThings(registry));
        all.addAll(git());
        all.addAll(theWeb());
        all.addAll(sessionAndTasks());
        all.addAll(providersAndModels());
        all.addAll(settings());
        all.addAll(helpAndExiting(registry));
        return all;
    }

    /**
     * The commands a resumed run runs in, each new and dispatching through {@code registry}.
     *
     * @param registry the registry a resumed run dispatches its actions through
     * @return the makers the {@code resume} command is built with
     */
    public ResumableRuns resumableRuns(CommandRegistry registry) {
        Supplier<ChatCommand> chats = () -> new ChatCommand(registry, conversation, rules);
        return new ResumableRuns(chats, () -> new AgentCommand(registry, harness, agentHarness),
                                 kind -> loop(kind, chats),
                                 () -> new WorkersCommand(workerRunner(), rules.workers(),
                                                          services.session(),
                                                          services.background()));
    }

    private List<Command> askingTheAi(CommandRegistry registry) {
        ResumableRuns runs = resumableRuns(registry);
        return List.of(runs.chats().get(),
                       new EditCommand(tasks, prompts, autoCommit, services.reads()),
                       runs.agents().get(), loop(ResumePoint.LOOP, runs.chats()),
                       loop(ResumePoint.LOOPFRESH, runs.chats()), runs.workers().get(),
                       new ResumeCommand(runs, services.session(), services.background(),
                                         services.clock()),
                       new RunsCommand(RunsCommand::workingDirectory),
                       new PlanModeCommand(services.plans(), registry, services.session()));
    }

    /** The loop a resumed loop of the kind runs in: one that starts afresh, or one that carries on. */
    private LoopCommand loop(String kind, Supplier<ChatCommand> chats) {
        return ResumePoint.LOOPFRESH.equals(kind)
               ? new LoopFreshCommand(chats, services.session(), services.background(),
                                      services.failures())
               : new LoopCommand(chats, services.session(), services.background(),
                                 services.failures());
    }

    private List<Command> readingAndWritingFiles() {
        ReadBeforeEdit reads = services.reads();
        SessionFiles   files = new SessionFiles(services.session(), reads);
        return List.of(new ReadCommand(services.safeguards().rules(), services.treeWalk(), reads),
                       new MultiReadCommand(services.safeguards().rules(), services.treeWalk(),
                                            reads),
                       new WriteCommand(services.safeguards(), services.treeWalk(), files),
                       new MultiEditCommand(tasks, prompts, autoCommit, reads),
                       new LSCommand(services.safeguards().rules(), services.treeWalk(),
                                     services.clock()),
                       new StatCommand(services.safeguards(), services.clock()),
                       new DiffCommand(services.safeguards()),
                       new PatchCommand(services.safeguards(), reads),
                       new NotebookReadCommand(services.treeWalk(), reads, services.ticker()),
                       new NotebookEditCommand(services.safeguards(), services.treeWalk(), files,
                                               services.ticker()));
    }

    private List<Command> findingThings() {
        return List.of(new GrepCommand(new FileAccess(services.safeguards().rules(),
                                                      services.treeWalk()),
                                       settings.getUi(), services.themes(), services.ticker()),
                       new GlobCommand(services.treeWalk(), services.failures(), services.clock(),
                                       services.ticker()),
                       new SearchCommand(conversation, settings.getIndexing(), services.failures(),
                                         services.index()),
                       new IndexCommand(services.failures(), services.index()));
    }

    private List<Command> understandingCode() {
        return List.of(new AnalyzeCommand(tasks), new ExplainCommand(tasks), new SuggestCommand(tasks),
                       new RefactorCommand(tasks));
    }

    private List<Command> runningThings(CommandRegistry registry) {
        return List.of(new BashCommand(registry, services.safeguards(), safetyCheck,
                                       services.ticker()),
                       new JobCommand(services.safeguards(), safetyCheck,
                                      services.background().jobs(), services.ticker()),
                       new ExecuteCommand(this, services.treeWalk(), services.failures()),
                       new ShellCommand(this::newShell, ShellCommand::hasATerminal));
    }

    private List<Command> git() {
        return List.of(new CommitCommand(conversation, services.safeguards().readOnly(),
                                         services.repository()),
                       new PushCommand(services.safeguards().readOnly(), services.repository(),
                                       services.ticker()),
                       new UndoCommand(services.safeguards().readOnly(), services.repository()));
    }

    private List<Command> theWeb() {
        return List.of(new WebFetchCommand(conversation, settings.getSecurity()),
                       new WebSearchCommand(conversation, services.search()));
    }

    private List<Command> sessionAndTasks() {
        return List.of(new SessionCommand(services.session(), services.clock()),
                       new ContextCommand(services.projectContext()),
                       new TodoReadCommand(services.session()), new TodoWriteCommand(services.session()),
                       new TimerCommand(services.background().timers(), services.clock(),
                                        services.ticker()),
                       new CompactCommand(services.config(), model.budget()));
    }

    private List<Command> providersAndModels() {
        CopilotSignIn copilot = new CopilotSignIn(services.clock(), services.ticker(),
                                                  new HttpCopilotTransport());
        return List.of(new LoginCommand(providers, services.clock(), copilot),
                       new CopilotCommand(services::baseDir, model.completions(), copilot),
                       new ModelsCommand(providers));
    }

    private List<Command> settings() {
        return List.of(new ConfigCommand(services.config()),
                       new PermissionsCommand(services.permissions()),
                       new UberModeCommand(services.config()),
                       new ThemeCommand(services.config(), services.themes()),
                       new PromptCommand(services.safeguards().rules(), model.prompts(),
                                         services.clock()),
                       new UpdateCommand(services.updates()));
    }

    private List<Command> helpAndExiting(CommandRegistry registry) {
        return List.of(new HelpCommand(registry), new ClearCommand(),
                       new QuitCommand(services.background().jobs()));
    }
}
