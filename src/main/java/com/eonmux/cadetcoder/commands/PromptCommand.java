package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Manage AI prompt templates: list, show, edit, reset, reload.
 *
 * <p>This command is dispatched via {@link CommandRegistry.Command#execute(String[])}
 * with a hand-rolled argument parser (no picocli binding at runtime), so the
 * accepted contract is:
 *
 * <pre>
 *   prompt [list|show|edit|reset|reload] [name] [-c|--content &lt;text&gt;] [-f|--file &lt;path&gt;]
 * </pre>
 *
 * The positional name may appear before or after the options; option VALUES are
 * consumed positionally even when they happen to look like another option.
 *
 * <p>The class-level {@link Command} annotation is REQUIRED: this class is
 * registered as a picocli subcommand of the top-level CLI (see {@code Main}),
 * and picocli reads the subcommand name from it. There are no per-field
 * {@code @Parameters}/{@code @Option} bindings: the hand-rolled
 * {@link PromptArguments} parser reads the arguments.
 */
@Command(name = "prompt", description = "Show or edit the system prompts the AI is sent")
public final class PromptCommand implements CommandRegistry.Command {

    /** Only simple names are allowed, preventing path traversal into the prompts dir. */
    private static final Pattern VALID_PROMPT_NAME = Pattern.compile("[A-Za-z0-9_-]+");

    /** Sentinel prefix the engine returns when no template exists for a name. */
    private static final String NO_TEMPLATE_PREFIX = "No template found for prompt:";

    /** The run's file rules, which decide whether {@code -f} may read the file it names. */
    private final SecurityValidator    rules;
    /** The prompt templates shown, saved, removed and reloaded. */
    private final PromptTemplateEngine prompts;
    /** When a customised prompt was saved, as its {@code created} metadata says. */
    private final Clock                clock;

    /**
     * @param rules   the run's file rules, which decide whether {@code -f} may read the file it
     *                names
     * @param prompts the prompt templates shown, saved, removed and reloaded
     * @param clock   when a customised prompt was saved, as its {@code created} metadata says
     */
    public PromptCommand(SecurityValidator rules, PromptTemplateEngine prompts, Clock clock) {
        this.rules   = Objects.requireNonNull(rules, "rules");
        this.prompts = Objects.requireNonNull(prompts, "prompts");
        this.clock   = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public int execute(String[] args) {
        PromptArguments parsed = PromptArguments.parse(args);
        String          action = parsed.action().toLowerCase();
        if (action.equals("edit") || action.equals("reset")) {
            Integer refused = ModelDispatch.refuseSetupChange("prompt " + action);
            if (refused != null) {
                return refused;
            }
        }

        try {
            return perform(action, parsed);
        } catch (IOException | InvalidPathException e) {
            OutputFormatter.printError("Error during " + parsed.action() + " action: " + e.getMessage());
            return 1;
        }
    }

    private int perform(String action, PromptArguments parsed) throws IOException {
        switch (action) {
            case "list":
                return listPrompts();
            case "show":
                return showPrompt(parsed.promptName());
            case "edit":
                return editPrompt(parsed);
            case "reset":
                return resetPrompt(parsed.promptName());
            case "reload":
                return reloadPrompts();
            default:
                OutputFormatter.printError("Unknown action: " + parsed.action());
                OutputFormatter.printInfo("Available actions: list, show, edit, reset, reload");
                return 1;
        }
    }

    private int listPrompts() {
        OutputFormatter.printHeader("Available Prompt Templates");

        Map<String, String> available = prompts.listAvailablePrompts();

        OutputFormatter.printSubheader("Default Prompts");
        available.entrySet().stream()
               .filter(e -> e.getValue().equals("default"))
               .forEach(e -> OutputFormatter.printInfo("  " + e.getKey()));

        printUserOverrides(available);

        OutputFormatter.printInfo("\nUse '" + CommandUsage.prefix() + "prompt show <name>' to view a prompt");
        OutputFormatter.printInfo("Use '" + CommandUsage.prefix() + "prompt edit <name> -c \"content\"' to customize a prompt");

        return 0;
    }

    private static void printUserOverrides(Map<String, String> prompts) {
        OutputFormatter.printSubheader("User Overrides");
        boolean hasOverrides = false;
        for (Map.Entry<String, String> entry : prompts.entrySet()) {
            if (entry.getValue().equals("user")) {
                OutputFormatter.printInfo("  " + entry.getKey() + " (overridden)");
                hasOverrides = true;
            }
        }
        if (!hasOverrides) {
            OutputFormatter.printInfo("  (none)");
        }
    }

    private int showPrompt(String promptName) {
        // Validated before it is resolved to a file, as edit and reset do: a name like
        // "../../something" would otherwise escape the prompts directory.
        if (reportIfInvalidName(promptName)) {
            return 1;
        }

        String template = prompts.getRawPrompt(promptName);

        // Report absence as a failure instead of printing a null/sentinel body.
        if (isMissingTemplate(template)) {
            OutputFormatter.printError("Prompt not found: " + promptName);
            OutputFormatter.printInfo("Use '" + CommandUsage.prefix() + "prompt list' to see available prompts");
            return 1;
        }

        OutputFormatter.printHeader("Prompt Template: " + promptName);
        OutputFormatter.printInfo(template);

        return 0;
    }

    private int editPrompt(PromptArguments parsed) throws IOException {
        String promptName = parsed.promptName();
        if (reportIfInvalidName(promptName)) {
            return 1;
        }

        Optional<String> newContent = newPromptContent(parsed.content(), parsed.contentFile());
        if (newContent.isEmpty()) {
            return 1;
        }

        Map<String, String> metadata = new HashMap<>();
        metadata.put("source", "user");
        metadata.put("created", clock.instant().toString());

        prompts.saveCustomPrompt(promptName, newContent.get(), metadata);

        OutputFormatter.printSuccess("Prompt '" + promptName + "' has been customized");
        OutputFormatter.printInfo("Use 'prompt reset " + promptName + "' to restore the default");

        return 0;
    }

    /**
     * The new text of a prompt, from {@code -c} or else from the file {@code -f} names; says what
     * is wrong when neither yields any.
     *
     * @return the content, or empty when a reason was reported
     */
    private Optional<String> newPromptContent(String content, String contentFile)
            throws IOException {
        if (content != null) {
            return Optional.of(content);
        }
        if (contentFile == null) {
            OutputFormatter.printError("Please provide content with -c or -f option");
            return Optional.empty();
        }
        // Validate the path before reading so -f cannot read arbitrary files
        // (traversal, credential files, outside-project paths).
        if (!rules.isFileAccessAllowed(contentFile)) {
            OutputFormatter.printError("Access to file is not allowed: " + contentFile);
            return Optional.empty();
        }
        Path file = Paths.get(contentFile);
        if (!Files.exists(file)) {
            OutputFormatter.printError("File not found: " + contentFile);
            return Optional.empty();
        }
        return Optional.of(Files.readString(file));
    }

    private int resetPrompt(String promptName) {
        if (reportIfInvalidName(promptName)) {
            return 1;
        }

        // Delete the user override via the engine so the SAME prompts directory
        // is used as list/save (avoids re-deriving a divergent path / NPE).
        boolean deleted;
        try {
            deleted = prompts.deleteCustomPrompt(promptName);
        } catch (IOException e) {
            OutputFormatter.printError("Failed to delete prompt override: " + e.getMessage());
            return 1;
        }

        if (deleted) {
            OutputFormatter.printSuccess("Prompt '" + promptName + "' reset to default");
            return 0;
        }

        OutputFormatter.printWarning("No user override found for prompt '" + promptName + "'");
        return 1;
    }

    private int reloadPrompts() {
        prompts.clearCache();
        OutputFormatter.printSuccess("Prompt template cache cleared. Templates will be reloaded on next use.");
        return 0;
    }

    /**
     * Says what is wrong with a prompt name that is missing or is not a simple name.
     *
     * @return whether the name was rejected
     */
    private static boolean reportIfInvalidName(String promptName) {
        if (promptName == null || promptName.isEmpty()) {
            OutputFormatter.printError("Please specify a prompt name");
            return true;
        }
        if (!VALID_PROMPT_NAME.matcher(promptName).matches()) {
            OutputFormatter.printError("Invalid prompt name: " + promptName);
            return true;
        }
        return false;
    }

    /**
     * Whether the engine returned no usable template: either null, empty, or the
     * engine's "No template found for prompt:" sentinel produced for unknown names.
     */
    private static boolean isMissingTemplate(String template) {
        return template == null
               || template.isEmpty()
               || template.startsWith(NO_TEMPLATE_PREFIX);
    }


    @Override
    public String getUsage() {
        return "prompt [list|show|edit|reset|reload] [prompt-name] [-c content | -f file]";
    }
}
