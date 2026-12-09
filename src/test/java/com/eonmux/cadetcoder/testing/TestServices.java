package com.eonmux.cadetcoder.testing;

import com.eonmux.cadetcoder.CommandFactory;
import com.eonmux.cadetcoder.Services;
import com.eonmux.cadetcoder.Surroundings;
import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.ModelChoice;
import com.eonmux.cadetcoder.ai.ModelDirectory;
import com.eonmux.cadetcoder.ai.PromptSettings;
import com.eonmux.cadetcoder.auth.CopilotSignIn;
import com.eonmux.cadetcoder.commands.ActionRules;
import com.eonmux.cadetcoder.commands.AgentCommand;
import com.eonmux.cadetcoder.commands.AgentHarness;
import com.eonmux.cadetcoder.commands.AutoCommit;
import com.eonmux.cadetcoder.commands.CommandRegistry;
import com.eonmux.cadetcoder.commands.ConversationSession;
import com.eonmux.cadetcoder.commands.ConversationSettings;
import com.eonmux.cadetcoder.commands.HarnessSettings;
import com.eonmux.cadetcoder.commands.ProviderSettings;
import com.eonmux.cadetcoder.commands.ReadBeforeEdit;
import com.eonmux.cadetcoder.commands.ResumableRuns;
import com.eonmux.cadetcoder.commands.ShellSettings;
import com.eonmux.cadetcoder.commands.TaskSettings;
import com.eonmux.cadetcoder.config.CadetHome;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.context.ProjectKnowledge;
import com.eonmux.cadetcoder.harness.cadet.StandardHarness;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.util.Ticker;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.util.Set;

/**
 * Builds the services and commands a test needs, wired the way the program wires them.
 *
 * <p>An object mother. Every {@link #create()} builds new services over a configuration directory
 * of their own, with a session and a search index of their own under it, so a test sees nothing
 * another test left in them or saved, and a test states what it needs in one line rather than
 * repeating the wiring of {@code Main}.</p>
 *
 * <p>The model's requests go to the provider the settings name unless the test says who answers
 * them, with {@link #answeredBy(ModelChoice)}: a test of what is sent, or of what is done with the
 * reply, stands a fake in for the provider rather than reaching one.</p>
 *
 * <p>The services read the machine's clock, and reach no release and no search service, unless
 * the test hands in {@link Surroundings} of its own -- a test about time a {@link TestClock}, a test
 * about a search the answers it is about; see {@link TestSurroundings}.</p>
 */
public final class TestServices {

    /** The copy of models.dev the program ships, which it reads when no other can be had. */
    private static final String SHIPPED_CATALOG = "/catalog/models-dev-snapshot.json";

    private final Services       services;
    private final CommandFactory commands;

    private TestServices(Services services) {
        this.services = services;
        this.commands = new CommandFactory(services);
    }

    /**
     * New services, as a run of the program starts with them, over a new configuration directory
     * under {@code configurations/} in the {@link TestHome test home}.
     *
     * @return the services
     */
    public static TestServices create() {
        return create(newDirectory());
    }

    /**
     * New services that read the surroundings given, over a new configuration directory under
     * {@code configurations/} in the {@link TestHome test home}.
     *
     * @param surroundings the time, the releases and the search service the services read
     * @return the services
     */
    public static TestServices create(Surroundings surroundings) {
        return create(newDirectory(), surroundings);
    }

    /**
     * New services that read {@code clock}, over a new configuration directory under {@code configurations/} in the
     * {@link TestHome test home}.
     *
     * @param clock the time the services read
     * @return the services
     */
    public static TestServices at(Clock clock) {
        return create(TestSurroundings.at(clock));
    }

    /**
     * New services that read {@code clock} for the time of day and measure elapsed time on
     * {@code ticker}, over a new configuration directory under the test home directory the build
     * sets.
     *
     * @param clock  the time the services read
     * @param ticker what the services measure elapsed time on
     * @return the services
     */
    public static TestServices at(Clock clock, Ticker ticker) {
        return create(TestSurroundings.at(clock, ticker));
    }

    /**
     * New services whose requests to the model are answered by {@code model}, over a new
     * configuration directory under {@code configurations/} in the {@link TestHome test home}.
     *
     * @param model who answers every request the services put to a model
     * @return the services
     */
    public static TestServices answeredBy(ModelChoice model) {
        return answeredBy(newDirectory(), model);
    }

    /**
     * New services whose requests to the model are answered by {@code model}, over a
     * configuration directory the test chose; see {@link #create(Path)}.
     *
     * @param directory the configuration directory, which also holds what the services keep under
     *                  the base directory
     * @param model     who answers every request the services put to a model
     * @return the services
     */
    public static TestServices answeredBy(Path directory, ModelChoice model) {
        return handedOver(Services.open(new CadetHome(directory.toAbsolutePath()),
                                        TestSurroundings.offline(), model),
                          directory);
    }

    private static Path newDirectory() {
        Path configurations = TestHome.directory().resolve("configurations");
        try {
            Files.createDirectories(configurations);
            return Files.createTempDirectory(configurations, "cadet-");
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }

    /**
     * New services over a configuration directory the test chose, which also holds what the
     * services keep under the base directory.
     *
     * @param directory the configuration directory; its {@code config.json} is created with the
     *                  defaults when it is not there
     * @return the services
     */
    public static TestServices create(Path directory) {
        return create(directory, TestSurroundings.offline());
    }

    /**
     * New services that read the surroundings given, over a configuration directory the test
     * chose; see {@link #create(Path)}.
     *
     * @param directory    the configuration directory, which also holds what the services keep
     *                     under the base directory
     * @param surroundings the time, the releases and the search service the services read
     * @return the services
     */
    public static TestServices create(Path directory, Surroundings surroundings) {
        return handedOver(Services.open(new CadetHome(directory.toAbsolutePath()), surroundings),
                          directory);
    }

    private static TestServices handedOver(Services services, Path directory) {
        holdTheShippedCatalog(directory, services.clock());
        // The shipped location is under the working directory, which every test shares, and an
        // index stays locked by the engine that opened it.
        services.settings().getIndexing()
                .setIndexLocation(directory.toAbsolutePath().resolve("index").toString());
        services.handOver();
        return new TestServices(services);
    }

    /**
     * Gives the directory the model catalogue the program ships, as the copy of models.dev a run
     * keeps there, unless the test put its own entries there first.
     *
     * <p>Every set of services has a base directory of its own, and a catalogue with no copy of
     * models.dev under its base directory fetches one. Without this, each test that reads a
     * model's window or ceiling would ask models.dev over the network, and see whatever it
     * publishes that day.</p>
     *
     * <p>The copy is dated by the services' clock, so it is fresh at whatever moment the test
     * stands the services in; a copy dated by the machine would be from the future of a test
     * clock set earlier, which the catalogue does not trust, and models.dev would be asked.</p>
     */
    private static void holdTheShippedCatalog(Path directory, Clock clock) {
        Path copy = directory.toAbsolutePath().resolve("cache").resolve("models.json");
        try {
            if (!Files.exists(copy)) {
                copyTheShippedCatalog(copy);
            }
            Files.setLastModifiedTime(copy, FileTime.from(clock.instant()));
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }

    private static void copyTheShippedCatalog(Path copy) throws IOException {
        try (InputStream shipped = TestServices.class.getResourceAsStream(SHIPPED_CATALOG)) {
            if (shipped == null) {
                throw new IllegalStateException("the shipped catalogue is not on the classpath");
            }
            Files.createDirectories(copy.getParent());
            Files.copy(shipped, copy);
        }
    }

    /** @return the services */
    public Services services() {
        return services;
    }

    /** @return the time the services read */
    public Clock clock() {
        return services.clock();
    }

    /**
     * What a Copilot login is made with, as the commands are given it, except that GitHub cannot be
     * reached: a test never logs in for real.
     *
     * @return the sign-in
     */
    public CopilotSignIn copilot() {
        return new CopilotSignIn(clock(), ticker(), request -> {
            throw new IOException("GitHub is not reachable from a test");
        });
    }

    /** @return what the services measure elapsed time on */
    public Ticker ticker() {
        return services.ticker();
    }

    /** @return the run's settings, which a test may change before it builds what reads them */
    public Configuration settings() {
        return services.settings();
    }

    /**
     * The run's session, opened now if nothing opened it yet: a session of these services' own,
     * kept under their base directory.
     *
     * @return the session
     */
    public SessionStore session() {
        return services.session().get();
    }

    /** @return the timers, jobs and workers these services have going beside the conversation */
    public BackgroundWork background() {
        return services.background();
    }

    /** @return the files these services' session has seen, which a file it changes must be among */
    public ReadBeforeEdit reads() {
        return services.reads();
    }

    /** @return the run's session and what the model's conversation reads from it */
    public ConversationSession conversationSession() {
        return new ConversationSession(services.session(), services.queued(), services.requests(),
                                       services.background());
    }

    /**
     * @return the model as the commands are given it: its settings, the service every request is
     *         put through, the prompt templates and the prompt budget
     */
    public ModelAccess model() {
        return services.model();
    }

    /** @return the service every request to the model is put through */
    public CompletionService completions() {
        return services.model().completions();
    }

    /** @return the connectors, the catalogue, the providers' own listings and the windows */
    public ModelDirectory directory() {
        return services.directory();
    }

    /** @return what the commands that connect a provider or choose a model work with */
    public ProviderSettings providers() {
        return new ProviderSettings(services.config(), conversationSession().sessionId(),
                                    services.directory(), completions());
    }

    /** @return the settings of a conversation with the model, as the commands are given them */
    public ConversationSettings conversation() {
        return new ConversationSettings(model(), settings().getCompaction(),
                                        services.permissions(), conversationSession(), clock(),
                                        services.ticker());
    }

    /** @return the project notes, the repository and the search index, as the prompts read them */
    public ProjectKnowledge project() {
        return new ProjectKnowledge(services.projectContext(), services.repositoryContext(),
                                    services.index());
    }

    /** @return the auto-commit an edit records its change with, as the commands are given it */
    public AutoCommit autoCommit() {
        return new AutoCommit(settings().getGit(), services.repository(), services.clock());
    }

    /** @return what a run's world is held to, as the commands are given it */
    public ActionRules actionRules() {
        return new ActionRules(services.safeguards(), services.treeWalk(), workerPool(),
                               services.foundFiles());
    }

    /** @return a pool of workers whose ended scopes are disposed of in these services' registers */
    public WorkerPool workerPool() {
        return new WorkerPool(settings().getPerformance(), services.background()::scopeEnded,
                              services.ticker());
    }

    /** @return the settings an agent run is held to, as the commands are given them */
    public HarnessSettings harness() {
        return new HarnessSettings(conversation(), actionRules(), project());
    }

    /** @return a new {@code agent} command, acting through {@link #registry()} */
    public AgentCommand agent() {
        return new AgentCommand(registry(), harness(), agentHarness());
    }

    /** @return the harness an agent run is put to, as the commands are given it */
    public AgentHarness agentHarness() {
        return new StandardHarness();
    }

    /** @return the settings a prompt is built with, as the commands are given them */
    public PromptSettings prompts() {
        return new PromptSettings(model(), settings().getContext(), project());
    }

    /** @return what a command that asks the model about a file works with */
    public TaskSettings tasks() {
        return new TaskSettings(conversation(), services.safeguards(), services.treeWalk(),
                                services.failures());
    }

    /** @return what the interactive shell draws and keeps from the run's settings */
    public ShellSettings shell() {
        return new ShellSettings(services.baseDir(), services.themes(), services.safeguards(),
                                 model(), services.background());
    }

    /** @return the factory that builds the commands over these services */
    public CommandFactory commands() {
        return commands;
    }

    /** @return a new registry holding every command, as the program builds one */
    public CommandRegistry registry() {
        return commands.newRegistry();
    }

    /** @return the makers of resumed runs, as the {@code resume} command of a new registry has them */
    public ResumableRuns resumableRuns() {
        return commands.resumableRuns(registry());
    }

    /** @return the name of every command */
    public Set<String> commandNames() {
        return Set.copyOf(registry().getCommands().keySet());
    }

    /**
     * One command, wired as the program wires it, in a new registry of its own.
     *
     * @param type the command's class
     * @param <T>  the command's type
     * @return the instance registered in a new registry
     * @throws IllegalArgumentException when no command is of exactly that class
     */
    public <T extends CommandRegistry.Command> T command(Class<T> type) {
        return registry().getCommands().values().stream()
                         .filter(command -> command.getClass() == type)
                         .map(type::cast)
                         .findFirst()
                         .orElseThrow(() -> new IllegalArgumentException(
                                 "No command is a " + type.getSimpleName()));
    }
}
