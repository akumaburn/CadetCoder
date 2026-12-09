package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.ai.ClientSelection;
import com.eonmux.cadetcoder.ai.ClientSettings;
import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.ConnectorClients;
import com.eonmux.cadetcoder.ai.ContextWindow;
import com.eonmux.cadetcoder.ai.DefaultAIClientFactory;
import com.eonmux.cadetcoder.ai.ImageChannel;
import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.ModelChoice;
import com.eonmux.cadetcoder.ai.ModelConversation;
import com.eonmux.cadetcoder.ai.ModelDirectory;
import com.eonmux.cadetcoder.ai.OutputWindow;
import com.eonmux.cadetcoder.ai.PromptAttachments;
import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.ai.RecentRequests;
import com.eonmux.cadetcoder.ai.RequestShaping;
import com.eonmux.cadetcoder.ai.SharedOpening;
import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.ai.SystemPromptProvider;
import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.catalog.ProviderModelListing;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import com.eonmux.cadetcoder.build.UpdateCheck;
import com.eonmux.cadetcoder.commands.CommandCatalog;
import com.eonmux.cadetcoder.commands.FileSearchMemory;
import com.eonmux.cadetcoder.commands.PlanDraft;
import com.eonmux.cadetcoder.commands.QueuedMessages;
import com.eonmux.cadetcoder.commands.ReadBeforeEdit;
import com.eonmux.cadetcoder.commands.WebSearchSource;
import com.eonmux.cadetcoder.config.CadetHome;
import com.eonmux.cadetcoder.config.ConfigListener;
import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ContextEngineSource;
import com.eonmux.cadetcoder.context.ProjectContext;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.git.RepositoryContext;
import com.eonmux.cadetcoder.git.WorkingDirectoryRepository;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.logging.LoggedSession;
import com.eonmux.cadetcoder.logging.LoggingConfiguration;
import com.eonmux.cadetcoder.net.PromptCachePolicy;
import com.eonmux.cadetcoder.net.StreamRefusals;
import com.eonmux.cadetcoder.net.WireKnowledge;
import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.timers.TimerRegistry;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.ui.ConfiguredUi;
import com.eonmux.cadetcoder.ui.ConsoleNotices;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.eonmux.cadetcoder.util.Ticker;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The application services built for one run of the program, each of them once.
 *
 * <p>Read by wiring code alone: {@link Main}, which builds it, and {@link CommandFactory}, which
 * hands each command the services it needs through its constructor. No business class receives
 * this object or reaches a service through it.</p>
 *
 * <p>The session, the project notes, the repository, the search index and the services that talk
 * to the model are built by the first caller that needs them; see {@link OnFirstUse} for why. The
 * model's services keep their files under the base directory, which {@code --base-dir} moves, so
 * nothing reaches them before {@link #handOver()}.</p>
 *
 * <p>What the run holds for the whole process is built here as well, once, and handed to every
 * registry the run makes: the timers, jobs and workers going on beside the conversation, the files
 * the session has seen, and where walks of the project found the files a model named. The memories
 * of the model's services -- its ratios of characters to tokens, the pictures its next prompt
 * carries, and which models refused a cache marker or a stream -- are built once with them.</p>
 *
 * <p>What the run reads from outside the process -- the time, the origin repository's releases,
 * the search service -- comes in as {@link Surroundings} and reaches every service that needs it
 * from here, so a test that hands in its own decides all of it in one place.</p>
 *
 * <p>Thread-safe as far as the services it holds are: its own fields are final.</p>
 */
public final class Services {

    private final Surroundings                         surroundings;
    private final PlanDraft                            plans      = new PlanDraft();
    private final ConfigStore                          config;
    private final ActiveThemes                         themes;
    private final PermissionModes                      permissions;
    private final Safeguards                           safeguards;
    private final FailureReporter                      failures;
    private final ProjectTreeWalk                      treeWalk;
    private final BackgroundWork                       background;
    private final ReadBeforeEdit                       reads      = new ReadBeforeEdit();
    private final FileSearchMemory                     foundFiles;
    private final OnFirstUse<SessionStore>             session;
    private final QueuedMessages                       queued;
    private final RecentRequests                       requests;
    private final OnFirstUse<ProjectContext>           projectContext =
            new OnFirstUse<>(ProjectContext::new);
    private final OnFirstUse<Optional<GitIntegration>> repository     =
            new OnFirstUse<>(WorkingDirectoryRepository::open);
    private final RepositoryContext                    repositoryContext;
    private final ContextEngineSource                  index;
    private final ProviderRegistry                     providers  = new ProviderRegistry();
    private final ChatTemplateRegistry                 templates  = new ChatTemplateRegistry();
    private final ProviderModelListing                 listings;
    private final RequestMetricsRecorder               metrics;
    /** Who answers the model's requests, or {@code null} for the provider the settings name. */
    private final ModelChoice                          answering;
    private final OnFirstUse<ModelServices>            model;

    private Services(ConfigStore config, ActiveThemes themes, Surroundings surroundings,
                     ModelChoice answering) {
        Configuration settings = config.getConfig();
        this.surroundings      = Objects.requireNonNull(surroundings, "surroundings");
        this.foundFiles        = new FileSearchMemory(surroundings.ticker());
        this.config            = config;
        this.themes            = themes;
        this.permissions       = new PermissionModes(settings.getSecurity());
        this.safeguards        = new Safeguards(rulesFor(config), settings.getSecurity(), permissions,
                                                new ConsoleNotices());
        this.failures          = new FailureReporter(settings.getLogging());
        this.treeWalk          = new ProjectTreeWalk(settings.getIndexing());
        this.background        = backgroundOn(surroundings);
        this.session           = new OnFirstUse<>(this::openSession);
        this.queued            = new QueuedMessages(request -> session.get().addUserRequest(request));
        this.requests          = this::recentRequests;
        this.repositoryContext = new RepositoryContext(settings.getGit());
        this.index             = indexOver(settings, safeguards.rules(), surroundings.ticker());
        this.listings          = new ProviderModelListing(surroundings.ticker());
        this.metrics           = new RequestMetricsRecorder(surroundings.ticker());
        this.answering         = answering;
        this.model             = new OnFirstUse<>(this::modelServices);
    }

    /**
     * The timers, jobs and workers going on beside the conversation: the timers come due by the
     * run's clock, and the jobs' running times are measured on its ticker.
     */
    private static BackgroundWork backgroundOn(Surroundings surroundings) {
        return new BackgroundWork(new TimerRegistry(surroundings.clock()),
                                  new JobRegistry(surroundings.ticker()), new WorkerRegistry());
    }

    /** @return the run's session, under the base directory the command line settled on */
    private SessionStore openSession() {
        return new SessionStore(baseDir(), () -> directory().windows().tokens(settings().getAi()),
                                background.timers(), surroundings.clock());
    }

    /** The project's search index, opened by the first search or reindex. */
    private static ContextEngineSource indexOver(Configuration settings, SecurityValidator rules,
                                                 Ticker ticker) {
        return ContextEngineSource.onFirstUse(new ContextEngine.Settings(
                settings.getIndexing(), settings.getContext(), settings.getLogging(), rules, ticker));
    }

    /**
     * The services that talk to the model. The prompt templates are read from the base directory
     * the command line settled on; the model catalogue and the Copilot login follow the base
     * directory as the settings name it when they are read.
     *
     * @return the services, each new
     */
    private ModelServices modelServices() {
        ModelCatalog         catalog     = new ModelCatalog(this::baseDir, providers, clock());
        ContextWindow        windows     = new ContextWindow(catalog);
        OutputWindow         output      = new OutputWindow(catalog);
        PromptTemplateEngine prompts     = new PromptTemplateEngine(baseDir());
        SystemPromptProvider principles  = new SystemPromptProvider(prompts);
        TokenCalibration     calibration = new TokenCalibration();
        SharedOpening        opening     = new SharedOpening(principles,
                                                             CommandCatalog::openingBlocks);
        RequestShaping       shaping     = new RequestShaping(templates, new ImageChannel(catalog),
                new WireKnowledge(opening, output, new PromptCachePolicy(), new StreamRefusals()));
        return new ModelServices(new ModelDirectory(providers, catalog, listings, windows), prompts,
                                 new PromptBudget(windows, output, new PromptSize(calibration)),
                                 completions(shaping, principles, calibration));
    }

    /**
     * The service every request to the model is put through.
     *
     * @param shaping     how each request is shaped for the wire it goes out on
     * @param principles  the principles each system prompt is sent led by
     * @param calibration the run's ratios of characters to tokens, which every reply refines
     * @return the service, with no pictures yet attached to the next prompt
     */
    private CompletionService completions(RequestShaping shaping, SystemPromptProvider principles,
                                          TokenCalibration calibration) {
        return new CompletionService(
                answering != null ? answering : configuredChoice(shaping),
                new ModelConversation(this::sessionId,
                                      turn -> session.get().addToConversationHistory(turn),
                                      new PromptAttachments()),
                new CompletionService.RequestHandling(settings().getAi(), principles, metrics,
                                                      failures),
                calibration);
    }

    /** Who answers when the settings name the provider: the connector, or a legacy client. */
    private ModelChoice configuredChoice(RequestShaping shaping) {
        Configuration  settings = settings();
        ClientSettings clients  = new ClientSettings(settings.getAi(), settings.getUi(),
                                                     this::baseDir, this::sessionId);
        return new ClientSelection(settings.getAi(),
                                   new ConnectorClients(clients, providers, shaping, clock()),
                                   new DefaultAIClientFactory(clients, shaping, clock(), ticker()));
    }

    /** @return the id of the run's session, which opens it if nothing has yet */
    private String sessionId() {
        return session.get().getCurrentSessionId();
    }

    /**
     * The person's latest requests, read from the session only when something already opened it: a
     * run that has not is one in which the person asked nothing yet.
     */
    private List<String> recentRequests(int count) {
        return session.ifMade().map(store -> store.recentUserRequests(count)).orElse(List.of());
    }

    /** The file rules, protecting the settings file the run reads as well as the default one. */
    private static SecurityValidator rulesFor(ConfigStore config) {
        SecurityConfig security = config.getConfig().getSecurity();
        return config.namedConfigFile().map(file -> new SecurityValidator(security, file))
                     .orElseGet(() -> new SecurityValidator(security));
    }

    /**
     * Opens the run's configuration in its default place and builds the services over it.
     *
     * <p>The loggers and the console are process-wide, like {@code System.err}, so they are handed
     * the configuration the moment it is read: what opening it has to report is then logged and
     * drawn as the configuration says, rather than as the defaults would.</p>
     *
     * @param home         where global files live, {@code config.json} among them, unless the
     *                     configuration says otherwise
     * @param surroundings the time, the releases and the search service the run reads
     * @return the services, each new
     */
    public static Services open(CadetHome home, Surroundings surroundings) {
        Adoption adoption = new Adoption();
        return new Services(ConfigStore.open(home, new ConsoleNotices(), adoption), adoption.themes,
                            surroundings, null);
    }

    /**
     * Opens the run's configuration in its default place and builds the services over it, with
     * the model's requests answered by the choice given rather than by the provider the settings
     * name; see {@link #open(CadetHome, Surroundings)}.
     *
     * @param home         where global files live unless the configuration says otherwise
     * @param surroundings the time, the releases and the search service the run reads
     * @param answering    who answers the model's requests
     * @return the services, each new
     */
    public static Services open(CadetHome home, Surroundings surroundings, ModelChoice answering) {
        Adoption adoption = new Adoption();
        return new Services(ConfigStore.open(home, new ConsoleNotices(), adoption), adoption.themes,
                            surroundings, Objects.requireNonNull(answering, "answering"));
    }

    /**
     * Opens the file {@code --config} named and builds the services over it; see
     * {@link #open(CadetHome, Surroundings)}.
     *
     * @param home            where global files live unless the configuration says otherwise
     * @param namedConfigFile the file {@code --config} named
     * @param surroundings    the time, the releases and the search service the run reads
     * @return the services, each new
     */
    public static Services openNamed(CadetHome home, Path namedConfigFile,
                                     Surroundings surroundings) {
        Adoption adoption = new Adoption();
        return new Services(ConfigStore.openNamed(namedConfigFile, home, new ConsoleNotices(),
                                                    adoption),
                            adoption.themes, surroundings, null);
    }

    /**
     * Tells the process-wide loggers which session they log, and the process-wide console who
     * answers a confirmation in the person's place.
     *
     * <p>Called once the command line has been applied: the one who answers is the model, whose
     * services keep their files under the base directory, which {@code --base-dir} moves.</p>
     */
    public void handOver() {
        LoggingConfiguration.adoptSession(new LoggedSession(
                this::sessionId,
                () -> session.ifMade().map(SessionStore::changedSinceStart).orElse(false)));
        ConfiguredUi.answerInPlaceOfThePersonWith(
                new StandInAnswer(permissions, requests, model.get().completions()));
    }

    /** @return the time the run reads; its zone is the one local times are written in */
    public Clock clock() {
        return surroundings.clock();
    }

    /** @return what the run measures elapsed time on */
    public Ticker ticker() {
        return surroundings.ticker();
    }

    /** @return whether a newer build is available, asked of the origin repository's releases */
    public UpdateCheck updates() {
        return new UpdateCheck(surroundings.releases(), surroundings.clock());
    }

    /** @return where {@code websearch} sends its queries */
    public WebSearchSource search() {
        return surroundings.search();
    }

    /** @return the plan collected in plan mode, shared by every {@code plan} command of the run */
    public PlanDraft plans() {
        return plans;
    }

    /** @return the run's configuration, for the code that saves it and for wiring */
    public ConfigStore config() {
        return config;
    }

    /** @return the run's settings */
    public Configuration settings() {
        return config.getConfig();
    }

    /** @return the directory this tool keeps its files in, as the run's settings name it */
    public Path baseDir() {
        return Paths.get(config.getConfig().getBaseDir());
    }

    /** @return the themes in force in the run */
    public ActiveThemes themes() {
        return themes;
    }

    /** @return the run's permission modes */
    public PermissionModes permissions() {
        return permissions;
    }

    /** @return the run's safety policy: the file and command rules, settings and modes */
    public Safeguards safeguards() {
        return safeguards;
    }

    /** @return the reporter of failures that escaped a command */
    public FailureReporter failures() {
        return failures;
    }

    /** @return what a walk of the project skips */
    public ProjectTreeWalk treeWalk() {
        return treeWalk;
    }

    /** @return the timers, jobs and workers the session has going beside the conversation */
    public BackgroundWork background() {
        return background;
    }

    /** @return the files the session has seen, which a file it changes must be among */
    public ReadBeforeEdit reads() {
        return reads;
    }

    /** @return where walks of the project found the files a model named without a path */
    public FileSearchMemory foundFiles() {
        return foundFiles;
    }

    /** @return the run's session, opened by the first caller that needs it */
    public OnFirstUse<SessionStore> session() {
        return session;
    }

    /** @return the lines the person sent while a command was running */
    public QueuedMessages queued() {
        return queued;
    }

    /** @return the person's latest requests in the run's session, none before it is opened */
    public RecentRequests requests() {
        return requests;
    }

    /** @return the project notes ({@code CADET.md}), read by the first caller that needs them */
    public OnFirstUse<ProjectContext> projectContext() {
        return projectContext;
    }

    /** @return the project's repository, or its absence, opened by the first caller that needs it */
    public OnFirstUse<Optional<GitIntegration>> repository() {
        return repository;
    }

    /** @return where the work stands in the project's repository, as the prompts describe it */
    public RepositoryContext repositoryContext() {
        return repositoryContext;
    }

    /** @return the project's search index, opened by the first search or reindex */
    public ContextEngineSource index() {
        return index;
    }

    /**
     * @return the model as the commands are given it: its settings, the service every request is
     *         put through, the prompt templates and the prompt budget
     */
    public ModelAccess model() {
        ModelServices built = model.get();
        return new ModelAccess(settings().getAi(), built.completions(), built.prompts(),
                               built.budget());
    }

    /** @return the connectors, the catalogue, the providers' own listings and the windows */
    public ModelDirectory directory() {
        return model.get().directory();
    }

    /** @return what the run's requests to the model measured */
    public RequestMetricsRecorder metrics() {
        return metrics;
    }

    /**
     * The services that talk to the model, built together because each is built over the others.
     *
     * @param directory   the connectors, the catalogue, the providers' own listings and the windows
     * @param prompts     the prompt templates
     * @param budget      how many tokens a prompt may take
     * @param completions puts each request to the model
     */
    private record ModelServices(ModelDirectory directory, PromptTemplateEngine prompts,
                                 PromptBudget budget, CompletionService completions) {
    }

    /**
     * Hands a configuration that has just been read to the loggers and the console, keeps the
     * themes it put in force, and moves the log file when the command line changes where it is.
     */
    private static final class Adoption implements ConfigListener {

        private ActiveThemes themes;

        @Override
        public void read(Configuration config) {
            LoggingConfiguration.adopt(config);
            themes = new ActiveThemes(config.getUi());
            ConfiguredUi.adopt(config.getUi(), themes);
        }

        /** The log file follows the location, size cap and rotation count the command line set. */
        @Override
        public void changed(Configuration config) {
            CadetLogger.reopenLogFile();
        }
    }
}
