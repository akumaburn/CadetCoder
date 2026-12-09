package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import picocli.CommandLine.*;

import java.io.InputStream;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Scanner;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * The {@code plan} command: collects a plan a line at a time, records it into the session, and
 * offers to hand it to the agent.
 *
 * <p>The plan itself is a {@link PlanDraft}, shared with every other {@code plan} command of this
 * run, because a plan is made over several invocations. Thread-safe for the plan, which the draft
 * guards; an instance's own fields are set once, before it runs.</p>
 */
@Command (name = "plan", description = "Plan a change before any of it is made")
public final class PlanModeCommand implements CommandRegistry.Command, Callable<Integer> {

    @Parameters (index = "0..*", description = "Initial plan description")
    private String[] planParts;
    @Option (names = {"-e", "--exit"}, description = "Exit plan mode")
    private boolean exitPlanMode;
    // For testing - allows injection of custom input stream
    private InputStream inputStream = System.in;

    private final PlanDraft              draft;
    private final CommandRegistry        registry;
    /** The run's session, where a finished plan is recorded so a resume gives it back. */
    private final Supplier<SessionStore> sessions;

    /**
     * @param draft    the plan of this run, shared by every {@code plan} command
     * @param registry the registry the agent that runs a finished plan is dispatched through
     * @param sessions the run's session, where a finished plan is recorded
     */
    public PlanModeCommand(PlanDraft draft, CommandRegistry registry,
                           Supplier<SessionStore> sessions) {
        this.draft    = Objects.requireNonNull(draft, "draft");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
    }

    /**
     * Sets where the plan is read from when no shell is routing input; for tests.
     *
     * @param inputStream the stream to read lines from
     */
    public void setInputStream(InputStream inputStream) {
        this.inputStream = inputStream;
    }

    /**
     * Enters plan mode, or leaves it when asked to with {@code -e} or {@code --exit}.
     *
     * @param args the opening of the plan, or the exit flag
     * @return the exit code
     */
    @Override
    public int execute(String[] args) {
        if (Arrays.asList(args).contains("-e") || Arrays.asList(args).contains("--exit")) {
            return exitPlanMode(null);
        }
        return enterPlanMode(args);
    }

    /**
     * Exits plan mode and optionally executes the recorded plan.
     *
     * @param existingScanner the console scanner already reading {@code inputStream} (passed in when
     *                        invoked from the interactive {@link #enterPlanMode(String[])} loop so the
     *                        single Scanner that owns the stream is reused and previously buffered input
     *                        is not lost); {@code null} when invoked directly, in which case a fresh
     *                        Scanner is allocated for the y/n prompt.
     */
    private int exitPlanMode(Scanner existingScanner) {
        Optional<String> taken = takePlan();
        if (taken.isEmpty()) {
            return 0;
        }
        String planSnapshot = taken.get();
        OutputFormatter.printHeader("Exiting Plan Mode");
        OutputFormatter.printInfo("Your plan has been recorded:");
        UnifiedOutput.println(planSnapshot);
        recordInTheSession(planSnapshot);

        if (wantsItRunNow(existingScanner)) {
            OutputFormatter.printInfo("Executing plan with AI agent...");
            runWithTheAgent(planSnapshot);
        }
        OutputFormatter.printSuccess("Plan saved for future execution");
        draft.clear();
        return 0;
    }

    /**
     * Leaves plan mode and takes the plan, saying so when there is none to take.
     *
     * @return the plan, or empty when plan mode was off or nothing was planned
     */
    private Optional<String> takePlan() {
        PlanDraft.Exit exit = draft.leave();
        if (!exit.wasCollecting()) {
            OutputFormatter.printWarning("Not currently in plan mode");
            return Optional.empty();
        }
        if (exit.plan().isEmpty()) {
            OutputFormatter.printInfo("Exited plan mode with no plan");
            return Optional.empty();
        }
        return Optional.of(exit.plan());
    }

    /**
     * Records the plan where a session can give it back: the conversation is the part of a session
     * that is restored AND handed to the model, so a plan put there survives a resume as something
     * both the user and the model can still see.
     */
    private void recordInTheSession(String plan) {
        SessionStore session = sessions.get();
        session.addUserRequest("Plan for this session:\n" + plan);
        session.saveSession();
    }

    /**
     * Asks whether to run the plan now.
     *
     * <p>The caller's Scanner is reused when one was passed in, so the single Scanner owning the
     * input stream keeps any buffered bytes -- the y/n answer among them.</p>
     */
    private boolean wantsItRunNow(Scanner existingScanner) {
        Scanner scanner = existingScanner != null
                          ? existingScanner
                          : (OutputRouter.getInstance().isRouting() ? null : new Scanner(inputStream));
        String  rawResponse = PlanInput.line("Would you like to execute this plan now? (y/n): ", scanner);
        String  response    = rawResponse == null ? "" : rawResponse.trim().toLowerCase();
        return response.equals("y") || response.equals("yes");
    }

    /**
     * Hands the plan to the agent of this command's registry.
     *
     * <p>The registry reports the agent's failure, and the exit goes on: the plan is already
     * recorded, so the person can run it again.</p>
     */
    private void runWithTheAgent(String plan) {
        registry.executeCommand("agent", new String[] {plan});
    }

    private int enterPlanMode(String[] args) {
        if (!draft.begin(args)) {
            OutputFormatter.printWarning("Already in plan mode");
            return 0;
        }
        OutputFormatter.printHeader("Entering Plan Mode");
        OutputFormatter.printInfo("You are now in plan mode. Describe your plan in detail.");
        OutputFormatter.printInfo("Type 'done' or 'exit' when finished, or use '" + CommandUsage.prefix()
                + "plan --exit' to exit plan mode.");
        if (args.length > 0) {
            OutputFormatter.printSuccess("Initial plan recorded");
        }
        readThePlan(OutputRouter.getInstance().isRouting() ? null : new Scanner(inputStream));
        // No summary here: the loop cannot be left without going through exitPlanMode, which has
        // already shown the plan and said what became of it.
        return 0;
    }

    /**
     * Reads the plan a line at a time until the person says it is finished or the input ends.
     *
     * <p>Every way out goes through {@link #exitPlanMode}, because that is the only thing that does
     * anything with the plan: records it into the session, shows it back, and asks whether to act on
     * it. Leaving any other way would strand the plan in a buffer that {@code plan --exit} no longer
     * touches and the next {@code plan} overwrites.</p>
     */
    private void readThePlan(Scanner scanner) {
        while (draft.isCollecting()) {
            String rawLine = PlanInput.line("plan> ", scanner);
            if (rawLine == null || saysTheyAreFinished(rawLine.trim())) {
                exitPlanMode(scanner);
                return;
            }
            draft.append(rawLine.trim());
        }
    }

    /**
     * Whether a line typed at the {@code plan>} prompt means "that is the plan"; see
     * {@link PlanInput#saysTheyAreFinished}.
     *
     * @param line what was typed
     * @return {@code true} when the plan is finished and should be acted on
     */
    static boolean saysTheyAreFinished(String line) {
        return PlanInput.saysTheyAreFinished(line);
    }

    @Override
    public String getUsage() {
        return "plan [initial_description]\n"
             + "plan -e|--exit              leave plan mode and act on the plan";
    }

    @Override
    public Integer call() {
        String[] args = planParts != null ? planParts : new String[0];
        if (exitPlanMode) {
            return exitPlanMode(null);
        }
        return enterPlanMode(args);
    }
}