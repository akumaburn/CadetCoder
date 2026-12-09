package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.commands.InputRouter;
import com.eonmux.cadetcoder.config.CadetHome;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.LoggingConfig;
import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.git.AutoCommitScheduler;
import com.eonmux.cadetcoder.git.DelayedWork;
import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.logging.LoggingConfiguration;
import com.eonmux.cadetcoder.net.HttpClientTuning;
import com.eonmux.cadetcoder.net.PinnedConnection;
import com.eonmux.cadetcoder.session.SessionResumption;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ThemedLogConsole;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine;

import java.util.Optional;
import java.util.concurrent.Callable;

/*
 * picocli parses the global options and nothing else. No command is registered as a picocli
 * subcommand: every command reaches CommandRegistry through the @Parameters commandArgs catch-all,
 * and CommandRegistry runs all of them.
 *
 * picocli.CommandLine.HelpCommand must not be imported here: this project has a HelpCommand of
 * its own. "help" is served by CommandRegistry, and -h/--help/-V/--version come from
 * mixinStandardHelpOptions.
 */
// The name is what picocli prints as the program in "Usage: ... ", so it is the word the user
// actually types and the one the install instructions alias: "cadet", as every other message in
// the tool says, not the artifact's name.
/**
 * The application entry point: parses the command line, applies the global options to the
 * configuration, and runs the interactive shell, a script, or one command.
 *
 * <p>It is also the composition root. An invocation opens its configuration once the command line
 * has said which file that is, builds its {@link Services} over it once and a
 * {@link CommandFactory} over them, and everything it runs is constructed from those two.</p>
 *
 * <p>Not thread-safe: one instance serves one invocation, on the thread that parsed it.</p>
 */
@Command (name = "cadet",
          mixinStandardHelpOptions = true,
          versionProvider = com.eonmux.cadetcoder.build.BuildVersionProvider.class,
          description = "AI-assisted coding tool",
          // No picocli subcommands. A second dispatch path would have its own rules, and a
          // command name in the middle of a sentence could match a subcommand and run. Every
          // command parses its own arguments.
          //
          // Dispatch is CommandRegistry, once, for all of them. '/name' is the invocation form;
          // a bare name still resolves for convenience on the command line, and anything that is
          // not a command name goes to the model.
          footer = {
                  "",
                  "Run 'cadet help' to list every command, or 'cadet help <name>' for one.",
                  "The leading '/' is optional on the command line and required in the",
                  "interactive shell ('cadet -i').",
                  "",
                  "Anything that is not a command name is sent to the AI as a request."
          })
public class Main implements Callable<Integer> {

    /** Where global files live unless the configuration says otherwise. */
    private final CadetHome home;

    /** The time, the releases and the search service this invocation reads. */
    private final Surroundings surroundings;

    /** The services of this invocation, once {@link #overrideConfiguration()} has built them. */
    private Services services;

    /** Builds the registries this invocation runs its commands in, over {@link #services}. */
    private CommandFactory commands;

    /**
     * Scheduler for automatic commit operations when Git integration is enabled.
     */
    private AutoCommitScheduler autoCommitScheduler;

    /** The options that change the configuration for this run. */
    @Mixin
    private GlobalOptions options;

    /** The options that choose the model provider for this run. */
    @Mixin
    private ProviderOptions providerOptions;

    /** The options that choose which saved session this run carries on. */
    @Mixin
    private SessionOptions sessionOptions;

    /** Reads {@code --permissions}, refusing a name that is not a mode. */
    static final class PermissionModeConverter implements CommandLine.ITypeConverter<PermissionMode> {
        @Override
        public PermissionMode convert(String value) {
            return PermissionMode.parse(value).orElseThrow(() -> new CommandLine.TypeConversionException(
                    "'" + value + "' is not a permission mode: " + PermissionMode.names()));
        }
    }

    // --help/-h and --version/-V are provided by mixinStandardHelpOptions. Declared again here as
    // @Option fields they would shadow the mixin and break the short forms ("Unknown option:
    // '-h'"), so they are intentionally absent.

    @Option (names = {"-i", "--interactive"}, description = "Start in interactive shell mode")
    private boolean interactive;

    @Option (names = {"-s", "--script"}, description = "Run commands from script file")
    private String scriptFile;

    @Parameters (description = "Command and arguments to execute")
    private String[] commandArgs;

    /**
     * @param home         where global files live, and {@code config.json} with them, unless the
     *                     command line or the configuration says otherwise
     * @param surroundings the time, the releases and the search service the invocation reads
     */
    public Main(CadetHome home, Surroundings surroundings) {
        this.home         = home;
        this.surroundings = surroundings;
    }

    /**
     * Main entry point for the CadetCoder application.
     * This method parses command line arguments and executes the application.
     *
     * @param args Command line arguments
     */
    public static void main(String[] args) {
        int exitCode = execute(args);
        System.exit(exitCode);
    }

    /**
     * Builds the top-level parser.
     *
     * <p>Shared with the tests so the parsing rules they assert are the ones that actually run;
     * a copy of this configuration in a test would keep passing after someone changed the real
     * one.</p>
     *
     * @return the configured parser, over a new invocation in the user's {@link CadetHome}
     */
    static CommandLine newCommandLine() {
        return newCommandLine(Surroundings.ofThisMachine());
    }

    /**
     * Builds the top-level parser over a new invocation that reads the surroundings given.
     *
     * @param surroundings the time, the releases and the search service the invocation reads
     * @return the configured parser, over a new invocation in the user's {@link CadetHome}
     */
    private static CommandLine newCommandLine(Surroundings surroundings) {
        CommandLine cmd = new CommandLine(new Main(CadetHome.ofUser(), surroundings));

        // Never let a framework exception reach the user as a raw stack trace.
        cmd.setExecutionExceptionHandler(new FriendlyExecutionExceptionHandler());

        // An option this top-level parser does not recognise belongs to the command being invoked,
        // not to CadetCoder, so collect it as a positional instead of aborting.
        //
        // picocli parses the top level BEFORE the command name is routed, so without this
        // `cadet /read lines.txt --limit=3` fails with "Unknown option: '--limit=3'" and prints the
        // whole global usage block. The same applies to a natural-language request that contains a
        // dashed token. Options CadetCoder does define are still matched, and still win.
        cmd.setUnmatchedOptionsArePositionalParams(true);

        // Once free text begins, it is ALL free text: a later token that looks like an option is
        // part of the request, and is never parsed as a global option. A command name is only
        // recognised first, before any other positional, so `cadet please ls` reaches the model
        // while `cadet ls src` and `cadet --no-color ls src` run `ls`.
        cmd.setStopAtPositional(true);

        return cmd;
    }

    /**
     * Execute the application without calling System.exit.
     *
     * @param args Command line arguments
     * @return Exit code (0 for success, non-zero for errors)
     */
    public static int execute(String[] args) {
        return execute(args, Surroundings.ofThisMachine());
    }

    /**
     * Execute the application without calling System.exit, against the surroundings given.
     *
     * <p>A test runs the whole program through this with a clock, releases and a search service of
     * its own, so that a run never reaches GitHub or a search service.</p>
     *
     * @param args         Command line arguments
     * @param surroundings the time, the releases and the search service the run reads
     * @return Exit code (0 for success, non-zero for errors)
     */
    public static int execute(String[] args, Surroundings surroundings) {
        // Before anything logs: what a logger reports is drawn like every other line from here on.
        LoggingConfiguration.bindConsole(new ThemedLogConsole());
        // Before anything builds an HttpClient: the JDK freezes these into static fields when its
        // connection pool first initialises, so a later call would be silently ignored.
        HttpClientTuning.apply();
        // Likewise before jgit or anything else loads the JDK's HTTP protocol handler, which reads
        // this once and never again.
        PinnedConnection.allowHostHeader();

        CommandLine cmd = newCommandLine(surroundings);
        cmd.setExecutionStrategy(parseResult -> runWithOptionsApplied(cmd, parseResult));

        // Registered BEFORE execution so it is always in place.
        Runtime.getRuntime().addShutdownHook(ExitSteps.hook(cmd::getCommand));

        if (InputRouter.route(args, null, InputRouter.Mode.ARGV).isExplicit()) {
            return runExplicit(cmd, args);
        }
        return cmd.execute(args);
    }

    /**
     * Applies the global flags BEFORE the resolved command runs, then runs it. This is the
     * execution strategy: it runs after parsing, so the fields are populated, and before dispatch,
     * so the settings are in force for whichever command runs.
     */
    private static int runWithOptionsApplied(CommandLine cmd, CommandLine.ParseResult parseResult) {
        Main parsed = cmd.getCommand();
        if (parsed != null) {
            parsed.overrideConfiguration();
        }
        return new CommandLine.RunLast().execute(parseResult);
    }

    /**
     * Runs an explicit {@code /name ...} invocation, bypassing picocli's argument parsing entirely:
     * it is handed straight to the registry via {@link #call()}'s quick-command path.
     *
     * <p>Safe because the form is unambiguous: the leading slash says "this is a command", and no
     * global CadetCoder flag can precede it. It also means a command's own options are parsed by
     * that command alone, so {@code cadet /grep --limit 3 X} reaches grep with its flag intact rather
     * than failing on an option the top-level parser has never heard of.</p>
     */
    private static int runExplicit(CommandLine cmd, String[] args) {
        Main app = cmd.getCommand();
        app.commandArgs = args;
        return app.call();
    }

    /**
     * Main execution method for the application when running as a Callable.
     * This method handles configuration loading, command execution, and error handling.
     *
     * @return Exit code (0 for success, non-zero for errors)
     */
    @Override
    public Integer call() {
        try {
            overrideConfiguration();
            Configuration config = services.settings();
            startAutoCommit(config);

            // The one quiet line a newer release earns. Asked at most once a day, cached between
            // starts, silent in every failure; see UpdateCheck. The update command answers the
            // same question in full a moment later, so it is not asked twice in one run.
            if (!asksForTheUpdateCommand()) {
                services.updates().printNotice(services.baseDir());
            }

            int resumption = sessionOptions.open(services.session());
            if (resumption != SessionResumption.CARRY_ON) {
                return resumption;
            }
            return dispatch(config);
        } catch (RuntimeException e) {
            failures().handleException(e);
            return 1;
        }
    }

    /**
     * Who reports a failure that escaped: the run's reporter, or, when the failure came before the
     * configuration was read, one that knows only the shipped logging settings.
     */
    private FailureReporter failures() {
        return services != null ? services.failures()
                                : new FailureReporter(new LoggingConfig());
    }

    /**
     * Starts the auto-commit scheduler when this run asks for it.
     *
     * <p>Git is OPTIONAL (there is a --no-git flag), so running outside a repository is a normal
     * state, not an error. Git is touched only when a Git feature is actually requested:
     * AutoCommitScheduler.start() is a no-op unless auto-commit is enabled, so probing for a
     * repository on every run only produced noise.</p>
     */
    private void startAutoCommit(Configuration config) {
        if (!options.allowsGit(config.getGit()) || !config.getGit().isAutoCommitEnabled()) {
            return;
        }
        Optional<GitIntegration> repository = services.repository().get();
        if (repository.isPresent()) {
            autoCommitScheduler = new AutoCommitScheduler(repository.get(), config.getGit(),
                                                          services.safeguards().readOnly(),
                                                          DelayedWork.onItsOwnThread(services.clock()));
            autoCommitScheduler.start();
        } else {
            OutputFormatter.printInfo(
                    "Auto-commit is enabled but this directory is not a Git repository; skipping it.");
        }
    }

    /**
     * The session, when something in this run opened it; never opens one.
     *
     * @return the session, or empty when this run did not need one
     */
    Optional<SessionStore> startedSession() {
        return Optional.ofNullable(services).map(Services::session).flatMap(OnFirstUse::ifMade);
    }

    /**
     * What this invocation's requests to the model measured, for the summary printed on exit.
     *
     * @return the recorder, or empty when the invocation stopped before its services were built,
     *         and so before any request
     */
    Optional<RequestMetricsRecorder> metrics() {
        return Optional.ofNullable(services).map(Services::metrics);
    }

    /** Stops the auto-commit scheduler, when this run started one. */
    void stopAutoCommit() {
        if (autoCommitScheduler != null) {
            autoCommitScheduler.stop();
            DebugLogger.getInstance().debug("Main", "AutoCommitScheduler stopped");
        }
    }

    /** Runs what this invocation asked for: the shell, a script, one command line, or the banner. */
    private int dispatch(Configuration config) {
        InvocationRun run = new InvocationRun(services, commands);
        if (interactive) {
            run.startInteractiveMode();
            return 0;
        }
        if (scriptFile != null) {
            // Cleared before anything runs, so that even a command that somehow re-enters Main
            // cannot restart the script.
            String path = scriptFile;
            scriptFile = null;
            return run.script(path);
        }
        if (commandArgs != null && commandArgs.length > 0) {
            return run.commandLine(commandArgs, config);
        }
        // No arguments: greet the user instead of dumping the full option reference.
        OnboardingBanner.print(config);
        return 0;
    }

    /**
     * Whether this invocation is the update command itself.
     *
     * <p>The update command answers the same question the start-up notice asks, in full and
     * whether or not the answer is welcome, so the notice keeps quiet for it.</p>
     *
     * @return whether the user already asked for {@code update} by name
     */
    private boolean asksForTheUpdateCommand() {
        return commandArgs != null && commandArgs.length > 0
               && "update".equalsIgnoreCase(commandArgs[0].trim());
    }

    /**
     * Opens the configuration the command line names, applies the command-line flags to it, and
     * builds this invocation's services over the result; once per invocation.
     *
     * <p>It is applied by the execution strategy, before any command runs, and {@link #call()}
     * still calls it for the paths that do not go through that strategy (the explicit {@code /name}
     * form). Applying it twice would repeat the notices it prints ("Colored output disabled.",
     * "Using chat template: ..."), so it is idempotent.</p>
     *
     * @return the services of this invocation
     */
    Services overrideConfiguration() {
        if (services != null) {
            return services;
        }
        Services opened = options.namedConfigFile()
                                 .map(file -> Services.openNamed(home, file, surroundings))
                                 .orElseGet(() -> Services.open(home, surroundings));
        options.applyTo(opened.config(), opened.permissions(), providerOptions);
        opened.handOver();
        services = opened;
        commands = new CommandFactory(opened);
        return opened;
    }
}
