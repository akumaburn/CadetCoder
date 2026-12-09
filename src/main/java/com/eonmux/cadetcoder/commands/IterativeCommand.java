package com.eonmux.cadetcoder.commands;


import java.util.Map;
import java.util.Objects;

/**
 * Interface for commands that support iterative, multi-step execution with LLM interaction.
 * Commands implementing this interface can execute in steps, maintaining context between iterations.
 */
public interface IterativeCommand extends CommandRegistry.Command {

    /**
     * The title the run is announced under, or {@code null} to announce nothing.
     *
     * <p>Named by the command rather than by its Java type, and only once: a command that already
     * announces itself would otherwise open with two frames, the second naming an internal class.</p>
     *
     * <p>The default names the command, which is what the commands with no announcement of their own
     * (analyze, explain, refactor, search) need. A command that prints its own opening line returns
     * {@code null}.</p>
     *
     * @param args the command's arguments
     * @return the title, or {@code null} for no announcement
     */
    default String getRunTitle(String[] args) {
        String simple = getClass().getSimpleName();
        if (simple.endsWith("Command") && simple.length() > "Command".length()) {
            simple = simple.substring(0, simple.length() - "Command".length());
        }
        return simple.isEmpty() ? null : simple.toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Executes a single step of the command with the given context.
     *
     * @param args        The original command arguments
     * @param context     The context from previous steps
     * @param llmResponse The LLM response for this step (null for first step)
     * @return The result of this step execution
     */
    StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse);

    /**
     * Gets the initial prompt for the LLM to start the iterative process.
     *
     * @param args The command arguments
     * @return The initial prompt string
     */
    String getInitialPrompt(String[] args);

    /**
     * Checks if the command supports iterative execution for the given arguments.
     *
     * @param args The command arguments
     * @return true if iterative execution is supported
     */
    default boolean supportsIterativeExecution(String[] args) {
        return true;
    }

    /**
     * The system prompt the executor should use for the LLM calls it makes on follow-up turns.
     *
     * <p>By default this returns {@code null}, and {@link IterativeExecutor} falls back to its own
     * generic system prompt. A command whose first turn establishes a specific contract with the
     * model (an available-command catalog, a required response format, etc.) should override this
     * to return that same system prompt, so every follow-up turn is held to the identical contract
     * instead of degrading to a generic prompt that no longer advertises the catalog or format. A
     * degraded follow-up prompt is what lets a model improvise unparseable output (e.g. a shell
     * {@code cat} or a bare {@code ACTION} header) that ends the loop without completing the task.</p>
     *
     * @return the system prompt for follow-up LLM turns, or {@code null} to use the executor default
     */
    default String getIterativeSystemPrompt() {
        return null;
    }

    /**
     * The conversation a resumed run carries on from.
     *
     * <p>The executor starts a run's transcript with it, so every turn of a resumed run is shown what
     * the interrupted run did. Empty for a run that was not resumed.</p>
     *
     * @return the earlier run's transcript, oldest first
     */
    default java.util.List<String> priorTranscript() {
        return java.util.List.of();
    }

    /**
     * Represents the result of a command step execution.
     *
     * <p>Null-handling contract:
     * <ul>
     *   <li>{@code context} must not be null; the executor relies on it (e.g. {@code context.putAll(...)}).</li>
     *   <li>{@code output} may be null (callers guard for null before using it).</li>
     *   <li>{@code nextPrompt} may be null, but must not be null when {@code isComplete} is false,
     *       otherwise execution ends with a "no next prompt" warning.</li>
     * </ul>
     *
     * <p>Immutable apart from the context map it carries, which belongs to the run that made it; a
     * result is handed from one step to the next on the run's one thread.</p>
     */
    final class StepResult {

        /**
         * Who a step's next prompt is written for.
         *
         * <p>The executor has to route a prompt to the model or to the person at the terminal, and
         * reading the prompt cannot decide it, because a prompt is not only authored text.
         * {@code ChatCommand} builds its next prompt by embedding the output the last command
         * produced, so a {@code read} or {@code grep} over a file containing a yes/no or a "please
         * specify" would turn the model's own instruction into an unanswerable question aimed at the
         * user.</p>
         *
         * <p>Whoever writes the prompt knows the answer without guessing, so they say -- as
         * {@link #isError()} is decided by an explicit flag with only a narrow fallback.</p>
         */
        enum Audience {
            /** The prompt states a protocol only the model can satisfy. */
            MODEL,
            /** The prompt is a question for the person at the terminal. */
            USER
        }

        private final String              output;
        private final Map<String, Object> context;
        private final String              nextPrompt;
        private final Ending              ending;
        // null = undeclared -> the executor falls back to reading the prompt.
        private final Audience            audience;

        /**
         * Where the run stands after this step, and what it came to when it ended.
         *
         * <p>One value rather than a completion flag beside an error flag: a run that goes on has not
         * succeeded or failed yet, and a run the user took back is neither, so of the four
         * combinations of two flags only some are states a run can be in.</p>
         */
        private enum Ending {
            /** The run goes on with the next prompt. */
            GOING_ON,
            /** The run ended without saying how; {@link #isError()} reads the output. */
            ENDED,
            /** The run ended and did what it was asked. */
            SUCCEEDED,
            /** The run ended and failed. */
            FAILED,
            /** The run ended because the user took it back: neither a success nor a failure. */
            TAKEN_BACK
        }

        private StepResult(Ending ending, String output, Map<String, Object> context,
                           String nextPrompt) {
            this.ending     = ending;
            this.output     = output;
            this.context    = Objects.requireNonNull(context, "context cannot be null");
            this.nextPrompt = nextPrompt;
            this.audience   = null;
        }

        /** A copy of {@code base} with its audience replaced. */
        private StepResult(StepResult base, Audience audience) {
            this.ending     = base.ending;
            this.output     = base.output;
            this.context    = base.context;
            this.nextPrompt = base.nextPrompt;
            this.audience   = audience;
        }

        /**
         * A step after which the run goes on, with an unspecified error state (the executor
         * classifies it via the heuristic in {@link #isError()}).
         *
         * @param output     human-readable output for this step; may be null
         * @param context    the context to propagate to the next step; must not be null
         * @param nextPrompt the prompt for the next step; should be non-null, or the run ends with a
         *                   "no next prompt" warning
         * @return the result
         * @throws NullPointerException if {@code context} is null
         */
        public static StepResult continuing(String output, Map<String, Object> context,
                                            String nextPrompt) {
            return new StepResult(Ending.GOING_ON, output, context, nextPrompt);
        }

        /**
         * A step that ends the run without saying whether it succeeded; {@link #isError()} reads
         * the output for a structured sentinel.
         *
         * @param output  what the run came to
         * @param context the context to carry out of the run; must not be null
         * @return the result
         */
        public static StepResult completed(String output, Map<String, Object> context) {
            return new StepResult(Ending.ENDED, output, context, null);
        }

        /**
         * A copy of this result declaring its prompt as one only the model can answer.
         *
         * @return a new result; this one is unchanged
         */
        public StepResult addressedToModel() {
            return new StepResult(this, Audience.MODEL);
        }

        /**
         * A copy of this result declaring its prompt a question for the person at the terminal.
         *
         * @return a new result; this one is unchanged
         */
        public StepResult addressedToUser() {
            return new StepResult(this, Audience.USER);
        }

        /**
         * @return who the next prompt is for, or {@code null} when the producer did not say
         */
        public Audience getAudience() {
            return audience;
        }

        /**
         * Terminal success result: complete, explicitly not an error, no further prompt.
         *
         * @param output  what the run came to
         * @param context the context to carry out of the run; must not be null
         * @return the result
         */
        public static StepResult success(String output, Map<String, Object> context) {
            return new StepResult(Ending.SUCCEEDED, output, context, null);
        }

        /**
         * Terminal failure result: complete, explicitly an error, no further prompt.
         *
         * @param output  why the run failed
         * @param context the context to carry out of the run; must not be null
         * @return the result
         */
        public static StepResult failure(String output, Map<String, Object> context) {
            return new StepResult(Ending.FAILED, output, context, null);
        }

        /**
         * Terminal result for a run the user took back: complete, and neither a success nor a
         * failure.
         *
         * <p>Not an error, because nothing went wrong and the reason is not worth printing in red;
         * not a success either, because the task it was given is not done. The executor reports it
         * as {@link com.eonmux.cadetcoder.util.ExitCode#INTERRUPTED}, which is what {@code bash} and
         * {@code workers} report for the same event.</p>
         *
         * @param output  what to say about the run that was stopped
         * @param context the context to carry out of the run; must not be null
         * @return a completed result marked as taken back
         */
        public static StepResult interrupted(String output, Map<String, Object> context) {
            return new StepResult(Ending.TAKEN_BACK, output, context, null);
        }

        /** @return whether the run ends with this step */
        public boolean isComplete() {
            return ending != Ending.GOING_ON;
        }

        /** @return what the step has to say, or {@code null} */
        public String getOutput() {
            return output;
        }

        /** @return the context the next step is taken with */
        public Map<String, Object> getContext() {
            return context;
        }

        /** @return what the next step is asked, or {@code null} when there is none */
        public String getNextPrompt() {
            return nextPrompt;
        }

        /**
         * Whether this result represents a failure, used by the executor to choose the process
         * exit code. An explicit error state (set via {@link #success}, {@link #failure} or
         * {@link #interrupted}) is authoritative and should be the source of truth for all new code.
         *
         * <p>When the error state is unspecified, the fallback is restricted to a structured
         * {@code ERROR:} sentinel at the start of the output. Scanning the whole output for words like
         * "Error" or "not found" would misclassify successful output -- a grep whose matches merely
         * contain the word -- as a failure. The captured exit code is authoritative for command
         * results; this sentinel only flags steps that deliberately mark themselves as errors.</p>
         *
         * @return whether this step failed
         */
        public boolean isError() {
            if (hasExplicitErrorState()) {
                return ending == Ending.FAILED;
            }
            if (output == null) {
                return false;
            }
            String trimmed = output.trim();
            // Legacy success sentinels are never errors.
            if (trimmed.startsWith("Response:") || trimmed.startsWith("SUCCESS:")) {
                return false;
            }
            // Only a structured leading ERROR: sentinel counts as a failure here; arbitrary captured
            // output containing failure-like words must NOT be treated as an error.
            return trimmed.startsWith("ERROR:");
        }

        /**
         * Whether the run this step ended was taken back rather than finished or failed.
         *
         * @return whether the user asked for it to stop
         */
        public boolean isInterrupted() {
            return ending == Ending.TAKEN_BACK;
        }

        /** @return whether an explicit success or error state was given, rather than read from the output */
        public boolean hasExplicitErrorState() {
            return ending == Ending.SUCCEEDED || ending == Ending.FAILED || ending == Ending.TAKEN_BACK;
        }
    }
}