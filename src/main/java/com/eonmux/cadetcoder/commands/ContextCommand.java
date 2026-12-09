package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.ProjectContext;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import picocli.CommandLine.*;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Shows, creates, reloads or clears the project notes ({@code CADET.md}) the model is given.
 *
 * <p>{@link #execute} keeps nothing between calls, so one instance serves every thread. The fields
 * are picocli's bindings, read only by {@link #call} on the command-line path.</p>
 */
@Command (name = "context", description = "Show or rebuild the project notes (CADET.md)")
public final class ContextCommand implements CommandRegistry.Command, Callable<Integer> {

    private static final int SUMMARY_LINES = 10;

    /** The project notes the model is given, read from CADET.md the first time they are needed. */
    private final Supplier<ProjectContext> projectContext;

    @Parameters (index = "0", description = "Action: show, create, reload, clear", defaultValue = "show")
    private String action;

    @Option (names = {"-v", "--verbose"}, description = "Show detailed context information")
    private boolean verbose;

    /** @param projectContext the project notes the model is given, read on first use */
    public ContextCommand(Supplier<ProjectContext> projectContext) {
        this.projectContext = Objects.requireNonNull(projectContext, "projectContext");
    }

    @Override
    public Integer call() {
        String act = action != null ? action : "show";
        if (verbose) {
            return execute(new String[] {act, "-v"});
        }
        return execute(new String[] {act});
    }

    @Override
    public int execute(String[] args) {
        Invocation invocation = Invocation.parse(args);
        switch (invocation.action()) {
            case "show":
                return invocation.verbose() ? showFullContext() : showContextSummary();
            case "create":
                return createContext();
            case "reload":
                return reloadContext();
            case "clear":
                return clearContext();
            default:
                OutputFormatter.printError("Unknown action: " + invocation.action());
                OutputFormatter.printInfo("Valid actions: show, create, reload, clear");
                return 1;
        }
    }

    /**
     * The action and the level of detail asked for.
     *
     * @param action  the action, lower-cased
     * @param verbose whether the whole context was asked for rather than a summary
     */
    private record Invocation(String action, boolean verbose) {

        /**
         * Reads options and the action in any order: the first non-option token is the action, and
         * {@code -v}/{@code --verbose} may come before or after it.
         */
        static Invocation parse(String[] args) {
            String  act         = "show";
            boolean verboseMode = false;
            boolean actionSet   = false;
            for (String arg : args == null ? new String[0] : args) {
                if (arg == null) {
                    continue;
                }
                if (arg.equals("-v") || arg.equals("--verbose")) {
                    verboseMode = true;
                } else if (!arg.startsWith("-") && !actionSet) {
                    act = arg.toLowerCase();
                    actionSet = true;
                }
            }
            return new Invocation(act, verboseMode);
        }
    }

    private int showFullContext() {
        ProjectContext context = projectContext.get();
        if (!context.hasProjectContext()) {
            return reportNoContext();
        }
        printHeaderAndFiles(context);
        UnifiedOutput.println("\nContext content:");
        UnifiedOutput.println("================");
        ProgramOutput.println(context.getProjectContext());
        return 0;
    }

    private int showContextSummary() {
        ProjectContext context = projectContext.get();
        if (!context.hasProjectContext()) {
            return reportNoContext();
        }
        printHeaderAndFiles(context);
        String   content      = context.getProjectContext();
        String[] contentLines = content.split("\n");
        OutputFormatter.printInfo(String.format("Context size: %d lines, %d characters",
                                                contentLines.length, content.length()));
        UnifiedOutput.println("\nFirst 10 lines:");
        ProgramOutput.println(String.join("\n", Arrays.copyOfRange(
                contentLines, 0, Math.min(SUMMARY_LINES, contentLines.length))));
        if (contentLines.length > SUMMARY_LINES) {
            UnifiedOutput.println("... (" + (contentLines.length - SUMMARY_LINES) + " more lines)");
        }
        return 0;
    }

    private static int reportNoContext() {
        OutputFormatter.printWarning("No project context found (CADET.md)");
        OutputFormatter.printInfo("Use '" + CommandUsage.prefix() + "context create' to create a default context file");
        return 0;
    }

    private static void printHeaderAndFiles(ProjectContext context) {
        OutputFormatter.printHeader("Project Context");
        List<String> contextFiles = context.getContextFiles();
        if (!contextFiles.isEmpty()) {
            OutputFormatter.printInfo("Context files: " + String.join(", ", contextFiles));
        }
    }

    private int createContext() {
        try {
            boolean created = ProjectContext.createDefaultContextFile();

            // Reload to pick up the new file (or any pre-existing one).
            projectContext.get().reload();

            if (created) {
                OutputFormatter.printInfo("You can now edit CADET.md to customize your project context");
            } else {
                OutputFormatter.printInfo("CADET.md already exists; edit it to customize your project context");
            }
            return 0;
        } catch (IOException e) {
            OutputFormatter.printError("Failed to create context file: " + e.getMessage());
            return 1;
        }
    }

    private int reloadContext() {
        projectContext.get().reload();

        if (projectContext.get().hasProjectContext()) {
            OutputFormatter.printSuccess("Project context reloaded successfully");
        } else {
            OutputFormatter.printWarning("No project context found after reload");
        }

        return 0;
    }

    private int clearContext() {
        ProjectContext context = projectContext.get();

        if (!context.hasProjectContext()) {
            OutputFormatter.printInfo("No project context loaded; nothing to clear");
            return 0;
        }

        context.clear();
        OutputFormatter.printSuccess("Project context cleared; use '" + CommandUsage.prefix() + "context reload' to load it again");
        return 0;
    }

    @Override
    public String getUsage() {
        return "context [show|create|reload|clear] [-v|--verbose]";
    }
}
