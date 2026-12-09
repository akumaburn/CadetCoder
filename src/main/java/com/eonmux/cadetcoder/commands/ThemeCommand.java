package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.ToIntBiFunction;

/**
 * Theme management command optimized for TUI interface.
 * Provides comprehensive theme operations with TUI-specific previews and validation.
 */
@Command(name = "theme", description = "Show, preview or change the color theme")
public final class ThemeCommand implements CommandRegistry.Command, Callable<Integer> {

    /** The actions that change the theme in the settings, which only the user may do. */
    private static final Set<String> CHANGES_THE_THEME = Set.of("set", "apply", "reset");

    @Parameters(index = "0",
            description = "Action: list, set, preview, current, validate, reset "
                        + "(aliases: ls, apply, info, check)",
            defaultValue = "list")
    private String action = "list";

    @Parameters(index = "1", description = "Theme name (for set/preview actions)", defaultValue = "")
    private String themeName = "";

    @Option(names = {"-s", "--save"}, description = "Save theme selection to configuration")
    private boolean save = false;

    @Option(names = {"-v", "--verbose"}, description = "Show detailed information")
    private boolean verbose = false;

    /** The run's configuration, which a saved choice is written to. */
    private final ConfigStore  config;
    /** The themes in force in the run. */
    private final ActiveThemes themes;

    /**
     * @param config the run's configuration, which a saved choice is written to
     * @param themes the themes in force in the run
     */
    public ThemeCommand(ConfigStore config, ActiveThemes themes) {
        this.config = Objects.requireNonNull(config, "config");
        this.themes = Objects.requireNonNull(themes, "themes");
    }

    /**
     * Runs one {@code theme} invocation, on an instance that has never run one before.
     *
     * <p>The registry builds a single {@code ThemeCommand} and hands it every {@code theme} for the
     * life of the session, so the flags one invocation typed are otherwise still set for the next.
     * Putting all four fields back by hand before parsing would be a second statement of the
     * defaults the declarations already make, and one that says nothing when a field is added and
     * nobody remembers it.</p>
     *
     * @param args the argument vector
     * @return the exit code
     */
    @Override
    public int execute(String[] args) {
        return new ThemeCommand(config, themes).executeOnce(args);
    }

    private int executeOnce(String[] args) {
        // Parse command line arguments manually to handle edge cases
        parseArguments(args);
        // Refused with or without --save: the theme is kept in the settings held in memory, and
        // the next command that saves them writes it to the file.
        if (CHANGES_THE_THEME.contains(action.toLowerCase(Locale.ROOT))) {
            Integer refused = ModelDispatch.refuseSetupChange("theme " + action);
            if (refused != null) {
                return refused;
            }
        }
        return call();
    }

    private void parseArguments(String[] args) {
        // First separate option flags from positional arguments so that a leading
        // flag (e.g. "theme -s set dark") does not get misinterpreted as the action.
        List<String> positionals = new ArrayList<>();
        for (String arg : args) {
            if (arg.equals("-s") || arg.equals("--save")) {
                save = true;
            } else if (arg.equals("-v") || arg.equals("--verbose")) {
                verbose = true;
            } else {
                positionals.add(arg);
            }
        }

        if (!positionals.isEmpty()) {
            action = positionals.get(0);
        }
        if (positionals.size() > 1) {
            themeName = positionals.get(1);
        }
    }

    /**
     * Runs the parsed action.
     *
     * @return the exit code; {@code 1} for an action this command does not have
     */
    @Override
    public Integer call() {
        // An action typed as an empty string names nothing, and listing is what "theme" alone
        // means. Read into a local: writing it back would make this run's fallback the next run's
        // starting point.
        String requested = action == null || action.isEmpty() ? "list" : action;
        Optional<Action> chosen = Action.named(requested.toLowerCase());
        if (chosen.isEmpty()) {
            OutputFormatter.printError("Unknown action: " + requested);
            showUsage();
            return 1;
        }
        return chosen.get().run(this, new ThemeOptions(themeName, save, verbose));
    }

    /** The actions {@code theme} takes, each under its name and its alias. */
    private enum Action {
        LIST((theme, options) -> theme.listing(options).list(), "list", "ls"),
        SET((theme, options) -> theme.selection(options).set(), "set", "apply"),
        PREVIEW((theme, options) -> theme.selection(options).preview(), "preview"),
        CURRENT((theme, options) -> theme.listing(options).current(), "current", "info"),
        VALIDATE((theme, options) -> theme.listing(options).validate(), "validate", "check"),
        RESET((theme, options) -> theme.selection(options).reset(), "reset");

        private final ToIntBiFunction<ThemeCommand, ThemeOptions> body;
        private final List<String>                                names;

        Action(ToIntBiFunction<ThemeCommand, ThemeOptions> body, String... names) {
            this.body  = body;
            this.names = List.of(names);
        }

        /** @return the action typed as {@code name}, which is already lower-cased */
        static Optional<Action> named(String name) {
            for (Action candidate : values()) {
                if (candidate.names.contains(name)) {
                    return Optional.of(candidate);
                }
            }
            return Optional.empty();
        }

        int run(ThemeCommand theme, ThemeOptions options) {
            return body.applyAsInt(theme, options);
        }
    }

    /** The actions that only report, over this run's themes. */
    private ThemeListing listing(ThemeOptions options) {
        return new ThemeListing(options, config.getConfig().getUi(), themes);
    }

    /** The actions that put a theme in force, over this run's themes and configuration. */
    private ThemeSelection selection(ThemeOptions options) {
        return new ThemeSelection(options, config, themes);
    }

    /** Prints how the command is used, after an action it does not know. */
    private static void showUsage() {
        OutputFormatter.printInfo("Usage: cadet theme <action> [theme-name] [options]");
        OutputFormatter.printInfo("");
        OutputFormatter.printInfo("Actions:");
        OutputFormatter.printInfo("  list                    - List all available themes");
        OutputFormatter.printInfo("  set <name>             - Apply a specific theme");
        OutputFormatter.printInfo("  preview [name]         - Preview theme(s)");
        OutputFormatter.printInfo("  current                - Show current theme info");
        OutputFormatter.printInfo("  validate               - Validate theme configurations");
        OutputFormatter.printInfo("  reset                  - Reset to default theme");
        OutputFormatter.printInfo("");
        OutputFormatter.printInfo("Options:");
        OutputFormatter.printInfo("  --save, -s             - Save theme to configuration");
        OutputFormatter.printInfo("  --verbose, -v          - Show detailed information");
    }

    @Override
    public String getUsage() {
        return "theme <list|set|preview|current|validate|reset> [theme-name] [-s|--save] [-v|--verbose]\n"
             + "  Aliases: ls=list, apply=set, info=current, check=validate";
    }
}