package com.eonmux.cadetcoder.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.eonmux.cadetcoder.config.SettingValues.asApprovalMode;
import static com.eonmux.cadetcoder.config.SettingValues.asBoolean;
import static com.eonmux.cadetcoder.config.SettingValues.asList;
import static com.eonmux.cadetcoder.config.SettingValues.atLeast;
import static com.eonmux.cadetcoder.config.SettingValues.within;
import static com.eonmux.cadetcoder.config.SettingValues.withinLevels;
import static com.eonmux.cadetcoder.config.SettingValues.withinWorkerRange;

/**
 * Applies one {@code <section>.<property> = <value>} setting to a {@link Configuration}.
 *
 * <p>Every property that can be set is in the table of its section below, and a property that is
 * not there is refused with the list of those that are (see {@link SectionSettings}).</p>
 *
 * <h2>What is deliberately not settable here</h2>
 *
 * <p>{@code ai.providerApiKeys} is a per-provider map of credentials. {@code login} owns it: it
 * reads a key with {@code Console.readPassword} and refuses one given as an argument, precisely so
 * a credential never reaches the shell's history or this process's argument list, and a
 * {@code config} path for it would hand that back.</p>
 *
 * <p>Kept apart from {@link ConfigStore} so this is reachable without the singleton: the manager
 * owns process-wide state (the config file, the directory tree), and none of that is needed to
 * decide what a setting means.</p>
 *
 * <p>Stateless, and safe to use from any thread; the configuration it changes is not (see {@link Configuration}).</p>
 */
public final class ConfigOverrides {

    /** The one setting that is in no section. */
    private static final String BASE_DIR = "baseDir";

    /** Every section, in the order they are named to the user. */
    private static final Map<String, SectionSettings<?>> SECTIONS = sections(List.of(
            ai(), context(), indexing(), git(), ui(), performance(), security(), logging(), compaction()));

    /** The sections, as they are listed in a refusal. */
    private static final String SECTION_NAMES = String.join(", ", SECTIONS.keySet());

    private ConfigOverrides() {
    }

    /**
     * Applies one setting.
     *
     * @param config   the configuration to modify
     * @param key      {@code <section>.<property>}, or the name of a setting that is in no section
     * @param value    the new value, parsed according to the property's type
     * @throws IllegalArgumentException if the section or property is unknown, or the value does not
     *                                  parse as the property's type
     */
    public static void apply(Configuration config, String key, String value) {
        // Split once only. A provider option is 'ai.providerOptions.<provider>.<option>' and has to
        // reach its section whole, and splitting on every dot would accept 'ai.model.typo' as
        // 'ai.model'.
        String[] parts = key == null || key.isBlank() ? new String[0] : key.split("\\.", 2);
        if (parts.length == 1) {
            applyRoot(config, parts[0], value);
            return;
        }
        if (parts.length < 2) {
            throw new IllegalArgumentException(
                    "Invalid configuration key '" + key + "'. Expected format '<section>.<property>'.");
        }
        String             section  = parts[0].toLowerCase(Locale.ROOT);
        SectionSettings<?> settings = SECTIONS.get(section);
        if (settings == null) {
            throw new IllegalArgumentException(
                    "Unknown configuration section '" + section + "'. Valid sections: "
                    + SECTION_NAMES + ".");
        }
        settings.apply(config, parts[1], value);
    }

    /**
     * Applies a setting that lives outside every section.
     *
     * <p>{@code baseDir} is the only one. {@code cadet config} lists it under "paths", and
     * {@link Configuration}'s class comment names {@code cadet config baseDir <value>} as the way
     * to repair a corrupted base directory, so it has to be settable by that name.</p>
     *
     * @param config   the configuration to modify
     * @param property the setting name as typed
     * @param value    the new value
     */
    private static void applyRoot(Configuration config, String property, String value) {
        if (!BASE_DIR.equals(SettingNames.canonical(config, property))) {
            throw new IllegalArgumentException(
                    "Unknown configuration setting '" + property + "'. Settings in a section "
                    + "are named '<section>.<property>' (sections: " + SECTION_NAMES
                    + "); the only setting outside a section is 'baseDir'.");
        }
        config.setBaseDir(value);
    }

    private static Map<String, SectionSettings<?>> sections(List<SectionSettings<?>> tables) {
        Map<String, SectionSettings<?>> byName = new LinkedHashMap<>();
        tables.forEach(table -> byName.put(table.name(), table));
        return Collections.unmodifiableMap(byName);
    }

    private static SectionSettings<AiConfig> ai() {
        return SectionSettings.section("ai", Configuration::getAi)
                .property("model", (ai, p, v) -> ai.setModel(v))
                .property("escalateTo", (ai, p, v) -> ai.setEscalateTo(v))
                .property("provider", (ai, p, v) -> ai.setProvider(v))
                .property("apiKey", (ai, p, v) -> ai.setApiKey(v))
                .property("apiEndpoint", (ai, p, v) -> ai.setApiEndpoint(v))
                .property("localEndpoint", (ai, p, v) -> ai.setLocalEndpoint(v))
                .property("localModel", (ai, p, v) -> ai.setLocalModel(v))
                .property("temperature", (ai, p, v) -> ai.setTemperature((float) within(p, v, 0.0, 2.0)))
                // Floor of zero, not one: zero is how "no ceiling at all" is written, and it is the
                // shipped default, which a floor of one would make unreachable through this command.
                .property("maxTokens", (ai, p, v) -> ai.setMaxTokens(atLeast(p, v, 0)))
                .property("contextTokens", (ai, p, v) -> ai.setContextTokens(atLeast(p, v, 0)))
                .property("completionTimeoutSeconds", (ai, p, v) -> ai.setCompletionTimeoutSeconds(atLeast(p, v, 1)))
                .property("chatTemplate", (ai, p, v) -> ai.setChatTemplate(v))
                .property("zeroDataRetention", (ai, p, v) -> ai.setZeroDataRetention(asBoolean(p, v)))
                .property("uberMode", (ai, p, v) -> ai.setUberMode(asBoolean(p, v)))
                .family(KeyedAiSettings.PROVIDER_OPTION_PREFIX, "providerOptions.<provider>.<option>",
                        KeyedAiSettings::applyProviderOption)
                .family(KeyedAiSettings.MODEL_WINDOW_PREFIX, "modelContextTokens.<provider>/<model>",
                        KeyedAiSettings::applyModelWindow)
                .build();
    }

    private static SectionSettings<ContextConfig> context() {
        return SectionSettings.section("context", Configuration::getContext)
                .property("maxFiles", (context, p, v) -> context.setMaxFiles(atLeast(p, v, 1)))
                .property("maxLinesPerFile", (context, p, v) -> context.setMaxLinesPerFile(atLeast(p, v, 1)))
                .property("priorityFiles", (context, p, v) -> context.setPriorityFiles(asList(v)))
                .build();
    }

    private static SectionSettings<IndexingConfig> indexing() {
        return SectionSettings.section("indexing", Configuration::getIndexing)
                .property("enabled", (indexing, p, v) -> indexing.setEnabled(asBoolean(p, v)))
                .property("indexLocation", (indexing, p, v) -> indexing.setIndexLocation(v))
                .property("excludePatterns", (indexing, p, v) -> indexing.setExcludePatterns(asList(v)))
                .property("refreshIntervalMinutes",
                          (indexing, p, v) -> indexing.setRefreshIntervalMinutes(atLeast(p, v, 0)))
                .build();
    }

    private static SectionSettings<GitConfig> git() {
        return SectionSettings.section("git", Configuration::getGit)
                .property("enabled", (git, p, v) -> git.setEnabled(asBoolean(p, v)))
                .property("includeBranches", (git, p, v) -> git.setIncludeBranches(asBoolean(p, v)))
                .property("includeCommitHistory", (git, p, v) -> git.setIncludeCommitHistory(asBoolean(p, v)))
                .property("maxCommitHistory", (git, p, v) -> git.setMaxCommitHistory(atLeast(p, v, 1)))
                .property("autoCommitEnabled", (git, p, v) -> git.setAutoCommitEnabled(asBoolean(p, v)))
                .property("commitMessageTemplate", (git, p, v) -> git.setCommitMessageTemplate(v))
                .property("commitTrigger", (git, p, v) -> git.setCommitTrigger(v))
                .property("autoCommitIntervalMinutes",
                          (git, p, v) -> git.setAutoCommitIntervalMinutes(atLeast(p, v, 1)))
                .build();
    }

    private static SectionSettings<UiConfig> ui() {
        return SectionSettings.section("ui", Configuration::getUi)
                .property("colorEnabled", (ui, p, v) -> ui.setColorEnabled(asBoolean(p, v)))
                .property("colorTheme", (ui, p, v) -> ui.setColorTheme(v))
                .property("verbosityLevel", (ui, p, v) -> ui.setVerbosityLevel(withinLevels(p, v)))
                .property("showCommandOutput", (ui, p, v) -> ui.setShowCommandOutput(asBoolean(p, v)))
                .property("showThinking", (ui, p, v) -> ui.setShowThinking(asBoolean(p, v)))
                .property("interactivePrompts", (ui, p, v) -> ui.setInteractivePrompts(asBoolean(p, v)))
                .build();
    }

    private static SectionSettings<PerformanceConfig> performance() {
        return SectionSettings.section("performance", Configuration::getPerformance)
                .property("threads", (performance, p, v) -> performance.setThreads(withinWorkerRange(p, v)))
                .property("parallelProcessing",
                          (performance, p, v) -> performance.setParallelProcessing(asBoolean(p, v)))
                .build();
    }

    private static SectionSettings<SecurityConfig> security() {
        return SectionSettings.section("security", Configuration::getSecurity)
                .property("allowRemoteExecution", (security, p, v) -> security.setAllowRemoteExecution(asBoolean(p, v)))
                .property("allowedCommands", (security, p, v) -> security.setAllowedCommands(asList(v)))
                .property("allowedActions", (security, p, v) -> security.setAllowedActions(asList(v)))
                .property("sandboxMode", (security, p, v) -> security.setSandboxMode(asBoolean(p, v)))
                .property("readOnlyMode", (security, p, v) -> security.setReadOnlyMode(asBoolean(p, v)))
                .property("requireConfirmation", (security, p, v) -> security.setRequireConfirmation(asBoolean(p, v)))
                .property("allowOutsideProject", (security, p, v) -> security.setAllowOutsideProject(asBoolean(p, v)))
                .property("maxFileContentSize", (security, p, v) -> security.setMaxFileContentSize(atLeast(p, v, 1)))
                .property("commandApproval", (security, p, v) -> security.setCommandApproval(asApprovalMode(p, v)))
                .build();
    }

    private static SectionSettings<LoggingConfig> logging() {
        return SectionSettings.section("logging", Configuration::getLogging)
                .property("level", (logging, p, v) -> logging.setLevel(v))
                .property("logFile", (logging, p, v) -> logging.setLogFile(v))
                .property("consoleLoggingEnabled", (logging, p, v) -> logging.setConsoleLoggingEnabled(asBoolean(p, v)))
                .property("maxLogFiles", (logging, p, v) -> logging.setMaxLogFiles(atLeast(p, v, 1)))
                .property("maxLogSize", (logging, p, v) -> logging.setMaxLogSize(atLeast(p, v, 1)))
                .property("debugEnabled", (logging, p, v) -> logging.setDebugEnabled(asBoolean(p, v)))
                .property("sessionLoggingEnabled", (logging, p, v) -> logging.setSessionLoggingEnabled(asBoolean(p, v)))
                .property("structuredLogging", (logging, p, v) -> logging.setStructuredLogging(asBoolean(p, v)))
                .property("maxSessionLogSize", (logging, p, v) -> logging.setMaxSessionLogSize(atLeast(p, v, 1)))
                .property("maxSessionLogs", (logging, p, v) -> logging.setMaxSessionLogs(atLeast(p, v, 1)))
                .build();
    }

    private static SectionSettings<CompactionConfig> compaction() {
        return SectionSettings.section("compaction", Configuration::getCompaction)
                .property("enabled", (compaction, p, v) -> compaction.setEnabled(asBoolean(p, v)))
                .property("trigger", (compaction, p, v) -> compaction.setTrigger(within(p, v, 0.05, 1.0)))
                .property("target", (compaction, p, v) -> compaction.setTarget(within(p, v, 0.05, 1.0)))
                .property("keepHeadEntries", (compaction, p, v) -> compaction.setKeepHeadEntries(atLeast(p, v, 0)))
                .property("keepTailEntries", (compaction, p, v) -> compaction.setKeepTailEntries(atLeast(p, v, 0)))
                .build();
    }
}
