package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.UberMode;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Whether the classic agent's claim that it is finished is believed, or sent back to be checked.
 *
 * <p>The claim is not marked complete and nothing is announced as finished: the run simply takes
 * another turn, carrying the challenge as the correction its next prompt is built with. A model that
 * has nothing to add answers each question in turn, and once it has answered all of them without
 * acting on any, it is believed.</p>
 *
 * <p>The question cannot be asked where the claim is made: the claim ends a step, and a step's
 * prompt has already been built. So what is recorded is a correction for the NEXT prompt, carried in
 * the run's context beside the parse-failure and loop-guard corrections and cleared the moment a
 * reply parses -- and a count beside it, which running an action sets back to zero, so that a run
 * which does more work is questioned from the beginning again.</p>
 *
 * <p>Thread-safe as far as this class goes: it holds no state of its own; the run's context it
 * writes belongs to one thread.</p>
 */
final class AgentCompletionCheck {

    /** The context key the question about jobs left running is carried to the next prompt in. */
    static final String JOBS_QUESTION = "jobsQuestion";

    /** How the agent loop is told to go on, and how to end, when a claim is sent back. */
    private static final String FINISH_THE_AGENT_WAY =
            "Respond with exactly ONE ACTION_START/ACTION_END block if anything remains. If "
            + "everything really is done and verified, reply 'TASK COMPLETE: <summary>' again and "
            + "the run will end.";

    private final LoggingCommandSupport  log;
    /** The AI settings, which say whether a claim is questioned at all. */
    private final AiConfig ai;
    /** The session's jobs, of which the run's own still running are asked about. */
    private final JobRegistry            jobs;

    /**
     * @param log  where a question that was asked is recorded
     * @param ai   the AI settings, which say whether a claim is questioned at all
     * @param jobs the session's jobs, of which the run's own still running are asked about
     */
    AgentCompletionCheck(LoggingCommandSupport log, AiConfig ai, JobRegistry jobs) {
        this.log  = log;
        this.ai   = ai;
        this.jobs = jobs;
    }

    /**
     * Whether this claim of completion is sent back to be checked rather than believed.
     *
     * @param state   the run so far, for the task as it was originally given
     * @param context the run's context, which carries the count and the correction
     * @param claim   what the model said when it declared the work finished
     * @return {@code true} if the run goes on, {@code false} to accept the claim
     */
    boolean questioned(AgentState state, Map<String, Object> context, String claim) {
        if (askedAboutJobsLeftRunning(state, context)) {
            return true;
        }
        int passed = context.get("uberChecksPassed") instanceof Integer count ? count : 0;
        if (!UberMode.shouldQuestion(passed, ai) || !thereIsAstepLeftToAnswerIn(state, context)) {
            return false;
        }
        int round = passed + 1;
        context.put("uberChecksPassed", round);
        context.put("uberChallenge",
                    UberMode.challenge(round, new UberMode.Claim(
                                               state == null ? null : state.getTask(),
                                               context.get("plan") instanceof String filed ? filed : null,
                                               claim),
                                       FINISH_THE_AGENT_WAY));
        OutputFormatter.printInfo("Checking the claim that this is finished (" + round + " of "
                                  + UberMode.questionCount() + "). "
                                  + CommandUsage.prefix() + "ubermode off stops this.");
        log.logStep("Completion questioned", "Question " + round + " of " + UberMode.questionCount());
        return true;
    }

    /**
     * Whether this claim is sent back because jobs the run started are still running.
     *
     * <p>Asked whether or not uber mode is on, and before its questions: a run that ends here is
     * never told when its jobs end. See {@link JobsLeftRunning}.</p>
     */
    private boolean askedAboutJobsLeftRunning(AgentState state, Map<String, Object> context) {
        List<String>        askedAbout = askedAbout(context);
        List<BackgroundJob> running    = JobsLeftRunning.toAskAbout(jobs, askedAbout);
        if (running.isEmpty() || !thereIsAstepLeftToAnswerIn(state, context)) {
            return false;
        }
        context.put(JobsLeftRunning.ASKED_KEY, JobsLeftRunning.nowAskedAbout(askedAbout, running));
        context.put(JOBS_QUESTION, JobsLeftRunning.question(running, FINISH_THE_AGENT_WAY));
        OutputFormatter.printInfo("Jobs this run started are still running; asking whether the"
                                  + " answer needs them.");
        log.logStep("Completion questioned", running.size() + " jobs still running");
        return true;
    }

    /** The ids of the jobs the run has already been asked about. */
    private static List<String> askedAbout(Map<String, Object> context) {
        List<String> askedAbout = new ArrayList<>();
        if (context.get(JobsLeftRunning.ASKED_KEY) instanceof List<?> ids) {
            for (Object id : ids) {
                if (id instanceof String text) {
                    askedAbout.add(text);
                }
            }
        }
        return askedAbout;
    }

    /**
     * Whether the run could still take the step in which an answer would be read.
     *
     * <p>A run's budgets are checked at the START of a step and a claim of completion is made at
     * the END of one. A claim made on the last allowed step is therefore believed: sent back, it
     * would never be answered, and the run would end on its budget with the completion it had
     * actually claimed, and the summary it had written, discarded.</p>
     */
    private static boolean thereIsAstepLeftToAnswerIn(AgentState state, Map<String, Object> context) {
        if (state == null) {
            return true;
        }
        if (state.isOutOfSteps()) {
            return false;
        }
        int timeBudgetSec = context.get("timeoutSec") instanceof Integer seconds
                            ? seconds
                            : AgentOptions.UNLIMITED;
        return !state.isTimedOut(timeBudgetSec);
    }
}
