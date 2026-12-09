package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

/**
 * Shows the session's permission mode, or changes it.
 *
 * <p>{@code Shift+Tab} in the shell does the same as {@code permissions <next mode>}. A model may
 * read the mode and may not change it: a model that could choose {@code allow} could approve its
 * own commands.</p>
 *
 * <p>Holds no state, so one instance serves every thread; the mode itself is kept by
 * {@link PermissionModes}.</p>
 */
@Command (name = "permissions", description = "Show or change who approves commands and edits")
public final class PermissionsCommand implements CommandRegistry.Command, Callable<Integer> {

    /** The run's permission modes, which this shows and changes. */
    private final PermissionModes modes;

    /** @param modes the run's permission modes, which this shows and changes */
    public PermissionsCommand(PermissionModes modes) {
        this.modes = Objects.requireNonNull(modes, "modes");
    }

    @Override
    public Integer call() {
        return execute(new String[0]);
    }

    @Override
    public int execute(String[] args) {
        if (args == null || args.length == 0 || args[0] == null || args[0].isBlank()) {
            show();
            return 0;
        }
        if (args.length > 1) {
            OutputFormatter.printError("permissions takes one mode: " + PermissionMode.names() + ".");
            return 1;
        }
        Optional<PermissionMode> mode = PermissionMode.parse(args[0]);
        if (mode.isEmpty()) {
            OutputFormatter.printError("'" + args[0] + "' is not a permission mode. The modes are "
                                       + PermissionMode.names() + ".");
            return 1;
        }
        Integer refused = ModelDispatch.refuseSetupChange("permissions " + mode.get().label());
        if (refused != null) {
            return refused;
        }
        choose(mode.get());
        return 0;
    }

    /**
     * Puts the session in {@code mode}, and records and says so.
     *
     * @param mode the mode to change to
     */
    private void choose(PermissionMode mode) {
        modes.choose(mode);
        SessionLogger.getInstance().logSessionEvent("PERMISSION_MODE",
                "Permission mode is now " + mode.label());
        OutputFormatter.printSuccess("Permission mode: " + describe(mode));
    }

    /**
     * @param mode a mode
     * @return its name and what it does, as one phrase
     */
    static String describe(PermissionMode mode) {
        return mode.label() + " (" + mode.meaning() + ")";
    }

    private void show() {
        PermissionMode current = modes.current();
        OutputFormatter.printHeader("Permission mode: " + describe(current));
        for (PermissionMode mode : PermissionMode.values()) {
            OutputFormatter.println("  " + (mode == current ? "* " : "  ")
                                    + String.format("%-10s", mode.label()) + explain(mode));
        }
        OutputFormatter.printInfo("Shift+Tab moves to the next mode. 'permissions <mode>' picks one "
                                  + "for this session; 'config security.commandApproval <mode>' "
                                  + "saves the mode a session starts in.");
        OutputFormatter.printInfo("No mode allows what the screens refuse outright, such as rm or "
                                  + "a credential file, and only you can allow a force push.");
    }

    private static String explain(PermissionMode mode) {
        switch (mode) {
            case ASK:
                return "You are asked before a command or edit that needs approval.";
            case AUTO:
                return "The model decides, in a request of its own. The default.";
            case ALLOW:
                return "What needs approval goes ahead without anyone being asked.";
            case READ_ONLY:
            default:
                return "Nothing in the project is changed: writes, edits and commands are refused.";
        }
    }

    @Override
    public String getUsage() {
        return "permissions [ask|auto|allow|read-only]";
    }
}
