package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.GitConfig;
import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.UserPath;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParseResult;
import picocli.CommandLine.Spec;
import picocli.CommandLine;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

/**
 * The global options that change the configuration for one run, and how they are applied.
 *
 * <p>Mixed into {@link Main}'s command, so they are parsed with the rest of the command line and
 * listed with the rest of its options. The field names are what picocli shows as each option's
 * parameter label, so they are part of the help text.</p>
 *
 * <p>Not thread-safe: picocli fills it, and the run that parsed it applies it, on one thread.</p>
 */
final class GlobalOptions {

    /**
     * Injected by picocli so a flag that was absent can be told from one explicitly given as
     * {@code false}. Without it every run would overwrite persisted boolean settings with the default
     * {@code false} of the corresponding field.
     */
    @Spec (Spec.Target.MIXEE)
    private CommandLine.Model.CommandSpec spec;

    @Option (names = {"--config"},
             description = "Configuration file to read and write (default ~/.cadet/config.json)")
    private String configPath;

    @Option (names = {"--ai-endpoint"}, description = "AI API endpoint URL")
    private String aiEndpoint;

    @Option (names = {"--ai-model", "--model"}, description = "Model name to use")
    private String aiModel;

    @Option (names = {"--ai-temp"}, description = "Temperature for sampling")
    private Float aiTemperature;

    @Option (names = {"--context-tokens"},
             description = "Input context window in tokens (default: the model's published limit)")
    private Integer contextTokens;

    @Option (names = {"--no-color"}, description = "Disable colored output")
    private boolean noColor;

    @Option (names = {"--verbose"}, description = "Enable verbose output")
    private boolean verbose;

    @Option (names = {"--debug"}, description = "Enable debug logging to file")
    private boolean debug;

    @Option (names = {"--read-only"}, description = "Enable read-only mode")
    private boolean readOnly;

    @Option (names = {"--permissions"}, paramLabel = "<mode>",
             converter = Main.PermissionModeConverter.class,
             description = "Who approves commands and edits in this run: ask, auto, allow or "
                           + "read-only (default: security.commandApproval, which is auto)")
    private PermissionMode permissions;

    @Option (names = {"--no-git"}, description = "Disable Git integration")
    private boolean noGit;

    @Option (names = {"--base-dir"},
             description = "Base directory for storing global files")
    private String baseDir;

    /**
     * Whether Git integration should be considered active for this run.
     *
     * @param git the effective Git settings
     * @return {@code true} when neither {@code --no-git} nor the persisted configuration disabled Git
     */
    boolean allowsGit(GitConfig git) {
        return !noGit && git.isEnabled();
    }

    /**
     * The configuration file {@code --config} named.
     *
     * <p>Read before anything else, because every other flag is applied to whatever document this
     * names. A setting overridden onto the default configuration and then replaced by the named one
     * would have been accepted and silently lost.</p>
     *
     * @return the file, with a leading {@code ~} expanded; empty when the run uses the default one
     */
    Optional<Path> namedConfigFile() {
        if (configPath == null || configPath.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(Paths.get(UserPath.expanded(configPath)));
    }

    /**
     * Writes the command-line flags into the effective configuration.
     *
     * <p>Every setter is applied ONLY when the corresponding option was actually supplied: an absent
     * flag must not overwrite -- and, once any command calls {@code saveConfig()}, permanently erase
     * -- a persisted setting such as {@code security.readOnlyMode}.</p>
     *
     * @param store           the run's configuration, opened on {@link #namedConfigFile()}
     * @param modes           the run's permission modes, which {@code --permissions} chooses
     * @param providerOptions the provider options of the same command line, applied last
     */
    void applyTo(ConfigStore store, PermissionModes modes, ProviderOptions providerOptions) {
        // The flags belong to this run. Written into the configuration like any other change, they
        // were saved by the first command that saved anything -- see ConfigStore.applyForThisRunOnly.
        store.applyForThisRunOnly(() -> {
            Configuration config = store.getConfig();
            applyFlags(config, modes);
            providerOptions.applyTo(config.getAi());
        });
    }

    /**
     * Writes each flag that was given into the configuration, in the order the steps below are
     * taken: the base directory, the model settings, the stored switches, the permission mode, the
     * switches that change how the tool talks, and Git.
     */
    private void applyFlags(Configuration config, PermissionModes modes) {
        applyBaseDir(config);
        applyModelSettings(config.getAi());
        applyStoredSwitches(config);
        applyPermissionMode(modes);
        applyUiFlags(config);
        if (noGit || isOptionMatched("--no-git")) {
            config.getGit().setEnabled(!noGit);
        }
    }

    /**
     * Second, and before anything acts on a flag. Every path this tool writes -- the index, the
     * session log, the debug log -- hangs off the base directory, and the things after it do not
     * merely record settings: {@code --debug} builds the debug logger, which opens its file straight
     * away, from wherever the base directory was at that moment. Set afterwards, {@code --base-dir}
     * moved the base directory out from under a log that had already been opened somewhere else,
     * and the line announcing where to find it named a directory nothing was written to.
     *
     * <p>Applied only when {@code --base-dir} was actually given: deriving these three paths from
     * the default base directory on every run overwrote whatever the user had configured.</p>
     */
    private void applyBaseDir(Configuration config) {
        if (baseDir == null || baseDir.isEmpty()) {
            return;
        }
        String resolvedBaseDir = UserPath.expanded(baseDir);
        config.getIndexing().setIndexLocation(resolvedBaseDir + "/index");
        config.getLogging().setLogFile(resolvedBaseDir + "/logs/cadet.log");
        config.setBaseDir(resolvedBaseDir);
    }

    private void applyModelSettings(AiConfig ai) {
        if (aiEndpoint != null) {
            boolean hasScheme = aiEndpoint.startsWith("http://") || aiEndpoint.startsWith("https://");
            ai.setApiEndpoint(hasScheme ? aiEndpoint : "http://" + aiEndpoint);
        }
        if (aiModel != null) {
            ai.setModel(aiModel);
        }
        if (aiTemperature != null) {
            ai.setTemperature(aiTemperature);
        }
        if (contextTokens != null) {
            ai.setContextTokens(contextTokens);
        }
    }

    /**
     * Writes the boolean switches into the configuration.
     *
     * <p>A switch is written when it was matched on the command line (including an explicit
     * {@code --flag=false}), or when its field was set to {@code true} by a caller that did not go
     * through picocli parsing.</p>
     */
    private void applyStoredSwitches(Configuration config) {
        if (noColor || isOptionMatched("--no-color")) {
            config.getUi().setColorEnabled(!noColor);
        }
        if (verbose || isOptionMatched("--verbose")) {
            config.getUi().setVerbosityLevel(verbose ? UiConfig.VERBOSITY.VERBOSE.ordinal()
                                                     : UiConfig.VERBOSITY.NORMAL.ordinal());
        }
        if (debug || isOptionMatched("--debug")) {
            config.getLogging().setDebugEnabled(debug);
        }
        if (readOnly || isOptionMatched("--read-only")) {
            config.getSecurity().setReadOnlyMode(readOnly);
        }
    }

    /**
     * For this run only, as Shift+Tab is: a flag that rewrote the saved setting would outlive the run
     * it was given to.
     */
    private void applyPermissionMode(PermissionModes modes) {
        if (permissions == null) {
            return;
        }
        modes.choose(permissions);
        OutputFormatter.printSuccess("Permission mode: " + permissions.label() + " ("
                                     + permissions.meaning() + ").");
    }

    /**
     * Applies the flags that change how the tool talks to the user, and says so.
     *
     * <p>The console already follows the settings written above, so what is left beyond saying so
     * is switching the debug logger on. They run before dispatch, so {@code cadet --no-color ls} and
     * {@code cadet --no-color /ls} behave the same.</p>
     */
    private void applyUiFlags(Configuration config) {
        if (noColor) {
            OutputFormatter.printSuccess("Colored output disabled.");
        }
        if (verbose) {
            OutputFormatter.printSuccess("Verbose mode enabled.");
        }
        if (debug) {
            DebugLogger.getInstance().setDebugEnabled(true);
            OutputFormatter.printSuccess("Debug logging enabled. Log files in: "
                                         + config.getBaseDir() + "/logs/debug/");
        }
        if (readOnly) {
            config.getSecurity().setReadOnlyMode(true);
            OutputFormatter.printSuccess("Read-only mode enabled.");
        }
    }

    /**
     * Whether the given option was explicitly present on the command line.
     *
     * <p>Boolean {@code @Option} fields default to {@code false}, so the field alone cannot
     * distinguish "flag absent" from "flag explicitly false". Consulting the parse result keeps an
     * absent flag from overwriting (and, once any command calls {@code saveConfig()}, permanently
     * erasing) a persisted setting such as {@code security.readOnlyMode}.</p>
     *
     * @param name the option name to look for, e.g. {@code "--read-only"}
     * @return {@code true} when the option was matched during parsing
     */
    private boolean isOptionMatched(String name) {
        ParseResult parseResult = parseResult();
        return parseResult != null && parseResult.hasMatchedOption(name);
    }

    /** @return what picocli parsed, or {@code null} when this was not filled by a parse */
    private ParseResult parseResult() {
        CommandLine commandLine = spec == null ? null : spec.commandLine();
        return commandLine == null ? null : commandLine.getParseResult();
    }
}
