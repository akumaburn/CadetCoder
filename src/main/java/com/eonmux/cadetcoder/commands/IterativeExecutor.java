package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.session.ResumedContext;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Drives a command that works one step at a time, carrying the conversation between the steps.
 *
 * <h2>The two shapes a run can take</h2>
 *
 * <p>A command that needs nothing said to it, in a process with nobody to say it, is stepped for
 * its effects alone and never calls a model ({@link UnattendedRun}). Everything else is a
 * conversation ({@link ConversationRun}): a step reports where things stand, whoever is being asked
 * answers, and the answer becomes the next step's input.</p>
 *
 * <p>Not thread-safe: an executor runs one command at a time, and remembers the context its last
 * run ended with.</p>
 */
public final class IterativeExecutor {

    /**
     * Iterations are unbounded by default.
     *
     * <p>A fixed ceiling is the wrong stop condition for an agentic loop: it cuts off long tasks that
     * are making steady progress, while doing nothing about a run that is stuck on step three. What
     * ends a stuck run is {@link ActionLoopGuard} -- it refuses repetition that provably cannot
     * produce new information, and ends the run once several proposed actions in a row have made no
     * progress.</p>
     *
     * <p>An explicit ceiling can still be imposed with {@code -Dcadet.iterative.maxIterations=<n>};
     * {@code 0} or a negative value means unlimited.</p>
     */
    private static final int UNLIMITED_ITERATIONS = Integer.MAX_VALUE;

    /** The model, and the settings each conversation with it is held to. */
    private final ConversationSettings settings;
    private final int            maxIterations;
    private final UserAsk        ask;

    /**
     * The context key for the session's conversation that the run's transcript starts with.
     *
     * <p>A run in a restored session starts with the session's conversation, which the session
     * keeps for itself. What comes after it is the run's own; see {@link #ownTranscript}.</p>
     */
    static final String SESSION_TRANSCRIPT = "sessionTranscript";

    /** The context of the last run, as it stood when the run ended. */
    private Map<String, Object> lastContext = Map.of();

    /**
     * An executor that asks the session's model, and the person when one is there.
     *
     * @param settings the settings each conversation with the model is held to
     */
    public IterativeExecutor(ConversationSettings settings) {
        this.settings       = Objects.requireNonNull(settings, "settings");
        this.maxIterations  = resolveMaxIterations();
        this.ask            = InteractivePrompts.isOn() ? UserAsk.ofPerson(settings.standIn())
                                                        : UserAsk.ofNobody(settings.standIn());
    }

    /**
     * Resolves the per-run iteration ceiling.
     *
     * <p>Unlimited unless {@code cadet.iterative.maxIterations} names a positive count. {@code 0}, a
     * negative value, an unparseable value, or an unset property all mean unlimited -- so a task runs
     * until it finishes or until the progress guard stops it, and never because of a number nobody
     * chose.</p>
     *
     * @return the ceiling, or {@link #UNLIMITED_ITERATIONS}
     */
    private static int resolveMaxIterations() {
        String configured = System.getProperty("cadet.iterative.maxIterations");
        if (configured == null || configured.isBlank()) {
            return UNLIMITED_ITERATIONS;
        }
        try {
            int parsed = Integer.parseInt(configured.trim());
            return parsed > 0 ? parsed : UNLIMITED_ITERATIONS;
        } catch (NumberFormatException e) {
            return UNLIMITED_ITERATIONS;
        }
    }

    /**
     * Executes a command iteratively if it supports it, otherwise falls back to regular execution.
     *
     * @param command The command to execute
     * @param args    The command arguments
     * @return The exit code
     */
    public int execute(IterativeCommand command, String[] args) {
        if (!command.supportsIterativeExecution(args)) {
            return command.execute(args);
        }
        // Opened here, so a command that runs its own loop inside one step takes through it too.
        try (QueuedMessages.Conversation queued = settings.session().queued().open()) {
            return run(command, args, queued);
        }
    }

    /**
     * Runs the command, as a conversation or, with nobody there to talk to, step by step.
     *
     * @param queued where the messages the person sends while it runs come from
     * @return the exit code
     */
    private int run(IterativeCommand command, String[] args, QueuedMessages.Conversation queued) {
        try {
            Map<String, Object> context = newContext(command, args);
            lastContext = context;
            // A closed handle takes nothing, so a context kept after the run is harmless.
            context.put(QueuedMessages.CONTEXT_KEY, queued);
            return runIn(command, args, context);
        } catch (LLMException e) {
            return unanswered(e);
        } catch (IllegalStateException | InputCancelled e) {
            // Named for what the user did, not for the class that was driving it: the
            // absent-provider failure is an IllegalStateException whose message is already the
            // remedy, and a cancelled question ends the run the person cancelled.
            OutputFormatter.printError("The command could not finish: " + e.getMessage());
            // The stack trace goes to the debug log rather than to stderr, which would bypass output
            // routing and corrupt the TUI's immediate-mode screen.
            DebugLogger.getInstance().error("IterativeExecutor", "Iterative execution failed", e);
            return 1;
        }
    }

    /**
     * Runs the command in its context, as a conversation or step by step.
     *
     * <p>With nothing to open a conversation with, and nobody to open one with, the command is
     * stepped for its effects and what each step said is reported. What decides is whether anybody
     * is THERE, not whether they want to be asked things: a user who turned confirmations off still
     * expects a conversation.</p>
     *
     * @return the exit code
     */
    private int runIn(IterativeCommand command, String[] args, Map<String, Object> context) {
        String initialPrompt = command.getInitialPrompt(args);
        if ((initialPrompt == null || initialPrompt.isEmpty())
            && !InteractivePrompts.someoneIsThere()) {
            return new UnattendedRun(command, context).run(args, maxIterations);
        }
        announce(command, args);
        return new ConversationRun(command, context, ask, settings)
                .run(args, initialPrompt, maxIterations);
    }

    /**
     * Ends a run whose request to the model failed.
     *
     * <p>There is no model output to feed into the next step, so the run stops rather than reading
     * the backend's error text as an answer. A run the user stopped did not fail, and leaves on the
     * interrupted code like every other way a command is taken back. Any other failure is not an
     * ordinary one either: nothing was attempted, because the request never arrived, and a caller
     * that runs this many times over has to tell the two apart. See {@link ExitCode}.</p>
     *
     * @return the exit code
     */
    private static int unanswered(LLMException e) {
        if (e.getKind() == LLMException.Kind.STOPPED) {
            OutputFormatter.printWarning("Stopped before the model answered.");
            return ExitCode.INTERRUPTED;
        }
        reportAiFailure(e);
        return ExitCode.UNREACHABLE;
    }

    /**
     * The state a run starts from.
     *
     * <p>A resumed run reopens the conversation it was told to continue, so the model is told what it
     * is resuming.</p>
     */
    private Map<String, Object> newContext(IterativeCommand command, String[] args) {
        Map<String, Object> context = new HashMap<>();
        context.put("command", command.getClass().getSimpleName());
        context.put("args", args != null ? Arrays.asList(args) : new ArrayList<>());
        context.put("startTime", System.currentTimeMillis());
        List<String> session = ResumedContext.forSession(settings.session().sessions(),
                                                         settings.ai(), settings.model().budget());
        context.put(SESSION_TRANSCRIPT, List.copyOf(session));
        List<String> history = new ArrayList<>(session);
        history.addAll(command.priorTranscript());
        context.put(RunTranscript.KEY, new RunTranscript(history));
        return context;
    }

    /**
     * The run's own part of its transcript: every entry but those of the session's conversation.
     *
     * <h2>Why the entries are matched in order</h2>
     *
     * <p>A long transcript is folded: a head of it is kept, the middle becomes one summary entry,
     * and a tail is kept. The session's entries can then sit on both sides of that entry, so no
     * single index marks where the run's own entries start. The session's entries are matched in
     * the order they were given, wherever the fold left them, and all else is the run's own.</p>
     *
     * @param context the context a run ended with
     * @return the run's own entries, oldest first
     */
    public static List<String> ownTranscript(Map<String, Object> context) {
        List<String> own     = new ArrayList<>();
        List<?>      history = RunTranscript.entriesIn(context);
        List<?> session = context.get(SESSION_TRANSCRIPT) instanceof List<?> given ? given : List.of();
        int     next    = 0;
        for (Object entry : history) {
            int at = session.subList(next, session.size()).indexOf(entry);
            if (at >= 0) {
                next += at + 1;
            } else {
                own.add(String.valueOf(entry));
            }
        }
        return own;
    }

    /**
     * How many entries of the session's conversation the run's transcript starts with.
     *
     * @param context the run's context
     * @return the count, {@code 0} for a session that was not restored
     */
    static int sessionEntries(Map<String, Object> context) {
        return context.get(SESSION_TRANSCRIPT) instanceof List<?> session ? session.size() : 0;
    }

    /**
     * The context the last run ended with.
     *
     * <p>Read by a command that saves where its run stopped. The executor owns the run's transcript,
     * and the command's own state is in the same map.</p>
     *
     * @return the context, empty before any run
     */
    public Map<String, Object> contextAtEnd() {
        return lastContext;
    }

    /**
     * Opens the run on screen and in the metrics.
     *
     * <p>A new run starts from an empty transcript, so its first request shares no prefix with
     * whatever ran before it. Without the reset the metrics would claim a cache hit against the
     * previous run's prompt, which the provider will not actually have.</p>
     */
    private void announce(IterativeCommand command, String[] args) {
        String runTitle = command.getRunTitle(args);
        // A command a model dispatched was already announced by the loop that dispatched it, naming
        // the same command and the same arguments one line above. A run title here repeats the
        // whole invocation a second time, inside the captured output, out of order with the record
        // that reports on it.
        if (runTitle != null && !runTitle.isBlank() && !InteractivePrompts.isModelDrivenWork()) {
            OutputFormatter.printHeader(runTitle);
        }
        settings.model().completions().metrics().resetConversation();
    }

    /**
     * What is sent for one turn: the conversation, then whatever is true of this moment alone.
     *
     * <h2>Why the momentary parts go last, and only last</h2>
     *
     * <p>A retry nudge and a timer that has come due are both about this turn rather than about the
     * conversation, and neither is recorded in the transcript. Placed anywhere but the end they
     * would change the prompt's leading bytes every time one of them appeared -- which is the
     * property prompt caching depends on, so a run where a timer fired every few minutes would pay
     * full price for its whole history every few minutes. See
     * {@link #buildPromptWithHistory(String, List)}.</p>
     *
     * <h2>Why a turn with nothing to add is byte-identical to the conversation</h2>
     *
     * <p>That is the ordinary case, and it is the one the cache is for. Appending a separator, a
     * newline or an empty section "for consistency" would make every turn differ from the one it
     * extends by exactly the bytes nobody needed, and the whole mechanism above would be defeated by
     * punctuation.</p>
     *
     * @param conversation the rendered transcript, which every turn extends
     * @param momentary    things true of this turn alone, in the order they should be read; entries
     *                     may be null or empty and are then not there at all
     * @return the prompt to send
     */
    static String turnPrompt(String conversation, String... momentary) {
        StringBuilder prompt = new StringBuilder(conversation == null ? "" : conversation);
        if (momentary != null) {
            for (String part : momentary) {
                if (part != null && !part.isEmpty()) {
                    prompt.append(part);
                }
            }
        }
        return prompt.toString();
    }

    /**
     * Reports a run that ran out of the iterations it was given.
     *
     * <p>Only reachable when an explicit ceiling was configured; iterations are unbounded by
     * default.</p>
     *
     * @param maxIterations the ceiling that was reached
     * @return the exit code
     */
    static int stoppedAtCeiling(int maxIterations) {
        OutputFormatter.printError("Stopped after the configured limit of " + maxIterations
                                   + " iterations without completing.");
        OutputFormatter.printInfo(
                "Raise or remove the limit with -Dcadet.iterative.maxIterations=<n> (0 = unlimited).");
        return 1;
    }

    /**
     * Prints an AI failure in the actionable form the user needs: what failed, and what to do about
     * it. The exception message already names the provider, the model, the HTTP status and the
     * remedy; the rate-limit case adds the wait the provider asked for.
     */
    private static void reportAiFailure(LLMException e) {
        OutputFormatter.printError("AI request failed: " + e.getMessage());
        if (e.getKind() == LLMException.Kind.RATE_LIMITED && e.getRetryAfter() != null) {
            OutputFormatter.printWarning("Provider asked to retry after "
                    + Math.max(1, e.getRetryAfter().toSeconds()) + "s.");
        }
    }

    /**
     * Renders the conversation so far as the user prompt.
     *
     * <h2>Append-only, because prompt caching matches on a shared prefix</h2>
     *
     * <p>The rendering is a plain in-order concatenation of every history entry, which makes each
     * turn's prompt a literal extension of the previous turn's. That is the property prompt caching
     * needs: a provider can serve the shared leading prefix from cache and only pay for the tail.</p>
     *
     * <p>A sliding window of the last few entries, or the current request repeated under a heading
     * of its own, would change the prompt's opening bytes every turn -- a cache miss on the whole
     * conversation, every turn.</p>
     *
     * <p>Two consequences to keep in mind when editing this:</p>
     * <ul>
     *   <li>The current request must NOT be appended again at the end. It is already the last history
     *       entry; the "respond to the most recent entry" instruction belongs in the system prompt,
     *       which is stable, rather than in a trailing line that would sit between one turn's text and
     *       the next and break the prefix.</li>
     *   <li>Nothing volatile (a timestamp, an iteration counter, a re-computed context snippet) may be
     *       inserted anywhere but the very end, for the same reason.</li>
     * </ul>
     *
     * @param currentPrompt the current turn's prompt; already present as the last history entry, and
     *                      used only as a fallback when history is somehow empty
     * @param history       every entry recorded so far, oldest first
     * @return the full conversation, oldest first
     */
    String buildPromptWithHistory(String currentPrompt, List<String> history) {
        return conversation(currentPrompt, history);
    }

    /**
     * {@link #buildPromptWithHistory}, for the turn that sends it.
     *
     * @param currentPrompt the current turn's prompt, used only when history is empty
     * @param history       every entry recorded so far, oldest first
     * @return the full conversation, oldest first
     */
    static String conversation(String currentPrompt, List<String> history) {
        if (history == null || history.isEmpty()) {
            return currentPrompt == null ? "" : currentPrompt;
        }
        return RunTranscript.render(history);
    }
}
