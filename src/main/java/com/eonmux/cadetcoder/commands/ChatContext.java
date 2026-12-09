package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Represents the context for a chat command execution.
 *
 * This class maintains the state of the chat command execution across multiple steps,
 * including the current step, user request, actions, and error information.
 * It is serialized to a map and passed between steps in the executeStep method.
 *
 * <p>Not thread-safe: a run's steps are taken one at a time, on one thread.</p>
 */
public final class ChatContext {

    /** The current step in the execution flow (e.g., "initial", "analyze_request", "execute_single_action") */
    private String step;
    
    /** The original user request that initiated the chat command */
    private String userRequest;
    
    /** Counter for tracking format retry attempts when AI response doesn't follow expected format */
    private int formatRetryCount;
    
    /** The current action being executed */
    private AIAction currentAction;
    
    /** The action that failed during execution, used for error handling and recovery */
    private AIAction failedAction;
    
    /** Output captured from the last command execution */
    private String lastCommandOutput;
    
    /** Error message captured from the last command execution */
    private String lastCommandError;
    
    /** Classification of the last error (e.g., "file_not_found", "permission", "validation") */
    private String lastErrorType;
    
    /** Additional details about the last error for more specific error handling */
    private String lastErrorDetails;
    
    /** Counter for tracking action retry attempts to prevent infinite retry loops */
    private int actionRetryCount;

    /**
     * How many actions in a row the safety screen has refused, with none run in between.
     *
     * <p>Kept apart from {@link #formatRetryCount} because a refused action followed the format: it
     * was read, and refused for what it would do. Counted in the format budget, two refusals ended
     * the run with a message about the format of a block that had none wrong with it.</p>
     */
    private int refusedActionCount;
    
    /** History of executed actions for loop detection and context awareness */
    private List<String> actionHistory = new ArrayList<>();

    /**
     * How many of uber mode's closing questions this run has answered since it last did any work.
     *
     * <p>A streak rather than a total. Running an action sets it back to zero, so the questions go
     * on for as long as the run keeps finding things to do, and the run ends only once the model
     * has answered every question in a row without acting on any of them.</p>
     *
     * <p>Carried through {@link #toMap()} for the same reason the loop guard is: a fresh context is
     * rebuilt on every step, so a count held only as a field would be zero again by the time the
     * next claim arrived and the run could be sent back for ever.</p>
     */
    private int uberChecksPassed;

    /**
     * The plan this run filed, verbatim, before any work.
     *
     * <p>Captured from the prose of the first reply that proposed an action, and never refreshed:
     * the plan is what the run declared it was setting out to do while the request was still fresh,
     * and it is the standard every closing question holds the work against. Left only in the
     * transcript, it drifted -- a run questioned at its end reconstructed "the plan" from whatever
     * its exploration had turned up, added the reconstruction as items, and was compelled by the
     * question's own rule to go and do them. Quoted back verbatim, the plan is the scope contract
     * instead of a recollection.</p>
     *
     * <p>Carried through {@link #toMap()} for the reason {@link #uberChecksPassed} is: held only as
     * a field it would be gone at the very step that needs it, since a fresh context is rebuilt on
     * every step.</p>
     */
    private String plan;

    /**
     * The ids of the running jobs this run has been asked about when it said it was done.
     *
     * <p>Carried through {@link #toMap()} for the reason {@link #uberChecksPassed} is: held only as
     * a field, it would be empty again by the next claim, and a run choosing to leave its jobs
     * running would be asked about them for ever. See {@link JobsLeftRunning}.</p>
     */
    private List<String> jobsAskedAbout = List.of();

    /**
     * Loop protection for this run.
     *
     * <p>Carried through {@link #toMap()} like {@code currentAction} is, because a fresh
     * {@code ChatContext} is rebuilt from the map on every step: a guard held only as a field would
     * be reset before it had observed anything and could never detect a loop. The map is passed
     * between steps in memory only and is never serialized, so holding a live object in it is safe.</p>
     */
    private ActionLoopGuard loopGuard = new ActionLoopGuard();

    /**
     * The executor's transcript of this run, the live one rather than a copy.
     *
     * <p>Carried through {@link #toMap()} like the loop guard, and for the same reason: a fresh
     * context is rebuilt from the map on every step, including the steps the chat runs within one
     * executor step. The first turn of a chat is sent by the chat itself, and has to reach this
     * transcript so that the executor's next turn repeats it. {@code null} when the step runs outside
     * an executor.</p>
     */
    private RunTranscript transcript;

    /** Map of found files (filename -> full path) for path resolution and substitution */
    private Map<String, String> foundFiles = new HashMap<>();

    /**
     * Returns this run's loop guard.
     *
     * @return the guard, never {@code null}
     */
    public ActionLoopGuard getLoopGuard() {
        return loopGuard;
    }

    /**
     * Returns the executor's transcript of this run.
     *
     * @return the live transcript, or empty when the step runs outside an executor
     */
    Optional<RunTranscript> getTranscript() {
        return Optional.ofNullable(transcript);
    }

    /**
     * Adopts a loop guard carried over from a previous step.
     *
     * @param loopGuard the guard to adopt; ignored when {@code null}
     */
    public void setLoopGuard(ActionLoopGuard loopGuard) {
        if (loopGuard != null) {
            this.loopGuard = loopGuard;
        }
    }

    public String getStep() {
        return step;
    }

    public void setStep(String step) {
        this.step = step;
    }

    public String getUserRequest() {
        return userRequest;
    }

    public void setUserRequest(String userRequest) {
        this.userRequest = userRequest;
    }

    public int getFormatRetryCount() {
        return formatRetryCount;
    }

    public void setFormatRetryCount(int formatRetryCount) {
        this.formatRetryCount = formatRetryCount;
    }

    public AIAction getCurrentAction() {
        return currentAction;
    }

    public void setCurrentAction(AIAction currentAction) {
        this.currentAction = currentAction;
    }

    public AIAction getFailedAction() {
        return failedAction;
    }

    public void setFailedAction(AIAction failedAction) {
        this.failedAction = failedAction;
    }

    public String getLastCommandOutput() {
        return lastCommandOutput;
    }

    public void setLastCommandOutput(String lastCommandOutput) {
        this.lastCommandOutput = lastCommandOutput;
    }

    public String getLastCommandError() {
        return lastCommandError;
    }

    public void setLastCommandError(String lastCommandError) {
        this.lastCommandError = lastCommandError;
    }
    
    public String getLastErrorType() {
        return lastErrorType;
    }
    
    public void setLastErrorType(String lastErrorType) {
        this.lastErrorType = lastErrorType;
    }
    
    public String getLastErrorDetails() {
        return lastErrorDetails;
    }
    
    public void setLastErrorDetails(String lastErrorDetails) {
        this.lastErrorDetails = lastErrorDetails;
    }

    /** @return how many closing questions this run has answered since it last did any work */
    public int getUberChecksPassed() {
        return uberChecksPassed;
    }

    public void setUberChecksPassed(int uberChecksPassed) {
        this.uberChecksPassed = Math.max(0, uberChecksPassed);
    }

    /** @return the plan this run filed before any work, or {@code null} when it filed none */
    public String getPlan() {
        return plan;
    }

    /**
     * Files the run's plan, once.
     *
     * @param plan the plan as the run stated it; a later filing is ignored, because a plan that
     *             can be replaced at claim time is not a plan, it is a rationalisation
     */
    public void setPlan(String plan) {
        if (this.plan == null && plan != null && !plan.isBlank()) {
            this.plan = plan.strip();
        }
    }

    /** @return the ids of the running jobs this run has been asked about when it said it was done */
    public List<String> getJobsAskedAbout() {
        return jobsAskedAbout;
    }

    public void setJobsAskedAbout(List<String> jobsAskedAbout) {
        this.jobsAskedAbout = jobsAskedAbout == null ? List.of() : List.copyOf(jobsAskedAbout);
    }

    public int getActionRetryCount() {
        return actionRetryCount;
    }

    public void setActionRetryCount(int actionRetryCount) {
        this.actionRetryCount = actionRetryCount;
    }

    public int getRefusedActionCount() {
        return refusedActionCount;
    }

    public void setRefusedActionCount(int refusedActionCount) {
        this.refusedActionCount = Math.max(0, refusedActionCount);
    }

    /** @return the signatures of the actions this run has taken, oldest first, read-only */
    public List<String> getActionHistory() {
        return Collections.unmodifiableList(actionHistory);
    }

    public void setActionHistory(List<String> actionHistory) {
        this.actionHistory = actionHistory == null ? new ArrayList<>()
                                                   : new ArrayList<>(actionHistory);
    }

    /**
     * Records an action's signature, keeping only the newest {@code maxSize} of them so the context
     * does not grow for the whole of a long run.
     *
     * @param signature the action's signature
     * @param maxSize   the most signatures to keep
     */
    public void recordAction(String signature, int maxSize) {
        actionHistory.add(signature);
        if (actionHistory.size() > maxSize) {
            actionHistory.subList(0, actionHistory.size() - maxSize).clear();
        }
    }

    /** @return the files this run has found, by name, read-only */
    public Map<String, String> getFoundFiles() {
        return Collections.unmodifiableMap(foundFiles);
    }

    public void setFoundFiles(Map<String, String> foundFiles) {
        this.foundFiles = foundFiles == null ? new HashMap<>() : new HashMap<>(foundFiles);
    }

    /**
     * Remembers where a file was found, so a later action that names it can be pointed there.
     *
     * @param fileName the file's name
     * @param path     where it is
     */
    public void rememberFoundFile(String fileName, String path) {
        foundFiles.put(fileName, path);
    }

    /**
     * Adopts the executor's transcript, the live one rather than a copy.
     *
     * @param transcript the transcript
     */
    void adoptTranscript(RunTranscript transcript) {
        this.transcript = transcript;
    }

    /**
     * The context as the map the executor carries to the next step.
     *
     * @return a new map; see {@link ChatContextMap} for what it holds
     */
    public Map<String, Object> toMap() {
        return ChatContextMap.of(this);
    }

    /**
     * The context a step was left in, rebuilt from the map the executor carries between steps.
     *
     * @param map what the previous step left behind, or {@code null} before any step has run
     * @param log where a value of the wrong type is reported
     * @return the rebuilt context; never null
     */
    static ChatContext fromMap(Map<String, Object> map, LoggingCommandSupport log) {
        return ChatContextMap.read(map, log);
    }
}
