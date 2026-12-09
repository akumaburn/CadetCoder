package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Shows every setting, shows one, or changes one and saves it.
 *
 * <p>Settings are shown under the names they are changed by, with every secret masked.</p>
 */
@Command (name = "config", description = "Show or change a setting")
public final class ConfigCommand implements CommandRegistry.Command {

    /** The run's configuration, which a setting is changed in and saved to. */
    private final ConfigStore store;

    /** @param store the run's configuration, which a setting is changed in and saved to */
    public ConfigCommand(ConfigStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    @Override
    public int execute(String[] args) {
        Configuration config = store.getConfig();
        switch (args.length) {
            case 0:
                return listSettings(config);
            case 1:
                return showSetting(config, args[0]);
            case 2:
                return changeSetting(args[0], args[1]);
            default:
                OutputFormatter.printError("Too many arguments.");
                OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
                return 1;
        }
    }

    /**
     * Applies one setting and saves it, confirming the value that was actually stored.
     *
     * @param option the setting as it is typed
     * @param value  the value given for it
     * @return the exit code
     */
    private int changeSetting(String option, String value) {
        Integer refused = ModelDispatch.refuseSetupChange("config " + option);
        if (refused != null) {
            return refused;
        }
        try {
            store.overrideFromCommandLine(Collections.singletonMap(option, value));
            return saveSetting(option, value);
        } catch (IllegalArgumentException e) {
            // Printed as it arrives. Every refusal from ConfigOverrides is already a whole
            // sentence naming what is wrong -- a misspelt property, a value outside its range,
            // a setting that no longer exists -- and prefixing them with "Invalid value for
            // '<key>':" would repeat the key and, for the last two, give the wrong reason: the
            // value is beside the point when the property does not exist.
            // Includes NumberFormatException (a subclass) from numeric config parsing.
            OutputFormatter.printError(e.getMessage());
            return 1;
        }
    }

    /**
     * Saves a setting already applied, and confirms the value it now holds.
     *
     * @param option the setting as it is typed
     * @param value  the value given for it, shown only when the setting cannot be read back
     * @return the exit code
     */
    private int saveSetting(String option, String value) {
        // Read back what is now in the configuration rather than echoing the argument. A
        // setting that normalises what it is given -- a path beginning with "~", or a blank
        // that means "back to the default" -- was otherwise confirmed with one value and
        // stored as another, and the difference showed up only on the next read.
        String displayValue = storedValue(option)
                .orElseGet(() -> SecretNames.maskIfSecret(option, value));
        if (!store.saveChoice(option)) {
            OutputFormatter.printError(
                    "Configuration change applied in memory but could not be saved to disk: " +
                    option + " = " + displayValue);
            return 1;
        }
        OutputFormatter.printSuccess("Configuration updated: " + option + " = " + displayValue);
        return 0;
    }

    /**
     * Prints every setting as {@code section.property = value}, grouped by section.
     *
     * <h2>Why not the JSON</h2>
     *
     * <p>The serialised {@code Configuration} is eighty lines of pretty-printed JSON, and through
     * the info formatter the whole document wears a bullet and a hanging indent. Worse, the shape it
     * shows is not the shape the setter takes: changing something requires
     * {@code config ai.model <value>}, and nothing in a nested document tells you to join the two
     * names with a dot. Printing the flattened keys means what you read is what you type back.</p>
     *
     * @param config the live configuration
     * @return {@code 0}, or {@code 1} if it could not be rendered
     */
    private int listSettings(Configuration config) {
        Optional<SettingsTree> tree = redactedTree(config);
        if (tree.isEmpty()) {
            return 1;
        }
        OutputFormatter.printHeader("Settings");
        for (SettingsTree.Section section : tree.get().sections()) {
            OutputFormatter.println();
            OutputFormatter.printSubheader(section.title());
            printRows(section.settings());
        }
        OutputFormatter.println();
        String prefix = CommandUsage.prefix();
        OutputFormatter.printInfo("Change one with '" + prefix + "config <name> <value>', "
                + "e.g. '" + prefix + "config ai.model gpt-4o'.");
        return 0;
    }

    /**
     * The value one setting now holds, with secrets already masked.
     *
     * @param name the setting as it is typed, {@code <section>.<property>} or a bare name
     * @return the value as it would be printed, or empty when nothing is called that
     */
    private Optional<String> storedValue(String name) {
        return redactedTree(store.getConfig())
                .flatMap(tree -> tree.find(name))
                .map(SettingsTree.Setting::value);
    }

    /** Prints one setting, so checking a value does not mean reading the whole file. */
    private int showSetting(Configuration config, String name) {
        Optional<SettingsTree> tree = redactedTree(config);
        if (tree.isEmpty()) {
            return 1;
        }
        Optional<SettingsTree.Setting> found = tree.get().find(name);
        if (found.isPresent()) {
            OutputFormatter.println(found.get().name() + " = " + found.get().value());
            return 0;
        }
        OutputFormatter.printError("No such setting: " + name);
        Set<String> known = new LinkedHashSet<>();
        for (SettingsTree.Setting setting : tree.get().all()) {
            known.add(setting.name());
        }
        List<String> near = InputRouter.suggest(name, known, 3);
        if (!near.isEmpty()) {
            OutputFormatter.printInfo("Did you mean: " + String.join(", ", near) + "?");
        }
        OutputFormatter.printInfo("Run '" + CommandUsage.prefix()
                + "config' with no arguments to see every setting.");
        return 1;
    }

    /** The configuration as settings with every secret already masked, or empty on failure. */
    private Optional<SettingsTree> redactedTree(Configuration config) {
        try {
            // Secrets are masked on a copy before display, so API keys never reach the console,
            // scrollback or CI logs. The live configuration and the file are untouched.
            return Optional.of(SettingsTree.redacted(config));
        } catch (IllegalArgumentException e) {
            OutputFormatter.printError("Failed to read configuration: " + e.getMessage());
            return Optional.empty();
        }
    }

    private static void printRows(List<SettingsTree.Setting> rows) {
        int width = 0;
        for (SettingsTree.Setting row : rows) {
            width = Math.max(width, row.name().length());
        }
        for (SettingsTree.Setting row : rows) {
            OutputFormatter.println("  " + row.name()
                    + " ".repeat(width - row.name().length()) + "  " + row.value());
        }
    }

    @Override
    public String getUsage() {
        return "config                      Show every setting\n"
             + "config <name>               Show one setting\n"
             + "config <name> <value>       Change one setting, and save it\n"
             + "  Names are <section>.<property>, exactly as they are listed.";
    }
}
