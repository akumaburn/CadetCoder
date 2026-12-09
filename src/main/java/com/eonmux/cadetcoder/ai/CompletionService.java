package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.CompletionAttempts.Asked;
import com.eonmux.cadetcoder.ai.CompletionAttempts.Recording;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.request.PromptImage;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.ui.OutputRouter;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The one point every completion funnels through: it chooses the model this tool talks to, and
 * puts each request to it.
 *
 * <p>The program builds one for a run, and every command and loop that talks to the model is given
 * it.</p>
 *
 * <p>Thread-safe. The active client is read and replaced under this object's monitor; each request
 * is carried by a {@link CompletionAttempts} of its own on the calling thread.</p>
 */
public final class CompletionService {

    /** System property scaling the pause between attempts at this layer; {@code 0} removes it. */
    public static final String RETRY_BACKOFF_PROPERTY = RetryBackoff.PROPERTY;

    /** Default pause, multiplied by the attempt number. */
    public static final long DEFAULT_RETRY_BACKOFF_MS = RetryBackoff.DEFAULT_MILLIS;

    /**
     * How each request is made and accounted for.
     *
     * <p>Immutable as a holder; thread-safe as its parts are.</p>
     *
     * @param ai         the AI settings: which model is asked, and the request defaults
     * @param principles the operating principles every request's system prompt is led by
     * @param metrics    measures each request, and keeps the run's totals
     * @param failures   records the cause of a request no attempt could complete
     */
    public record RequestHandling(AiConfig ai, SystemPromptProvider principles,
                                  RequestMetricsRecorder metrics, FailureReporter failures) {

        /**
         * Refuses a missing part, which the first request would otherwise fail on.
         *
         * @param ai         the AI settings
         * @param principles the operating principles
         * @param metrics    measures each request
         * @param failures   records the cause of a failed request
         */
        public RequestHandling {
            Objects.requireNonNull(ai, "ai");
            Objects.requireNonNull(principles, "principles");
            Objects.requireNonNull(metrics, "metrics");
            Objects.requireNonNull(failures, "failures");
        }
    }

    /** Who answers a request that does not name its own model. */
    private final ModelChoice       choice;
    /** The session the requests belong to: its id, and where the model's turns are recorded. */
    private final ModelConversation conversation;
    /** How each request is made and accounted for. */
    private final RequestHandling   handling;
    /** The run's token ratios, which every answer and every refusal for length teaches. */
    private final TokenCalibration  calibration;

    private AIClient activeClient;
    private boolean  initialized;

    /**
     * @param choice       who answers a request that does not name its own model, asked when the
     *                     first such request is made and again after {@link #resetActiveClient()}
     * @param conversation the run's session as the completions see it: its id, and where the
     *                     model's turns are recorded
     * @param handling     how each request is made and accounted for
     * @param calibration  the run's token ratios, which what the providers count teaches, shared
     *                     with what measures prompts
     */
    public CompletionService(ModelChoice choice, ModelConversation conversation,
                             RequestHandling handling, TokenCalibration calibration) {
        this.choice       = Objects.requireNonNull(choice, "choice");
        this.conversation = Objects.requireNonNull(conversation, "conversation");
        this.handling     = Objects.requireNonNull(handling, "handling");
        this.calibration  = Objects.requireNonNull(calibration, "calibration");
    }

    /**
     * Completes a prompt using the active AI client with default parameters.
     *
     * @param promptData The prompt to complete
     * @return The AI model's response
     */
    public String complete(PromptData promptData) {
        return complete(promptData, new HashMap<>());
    }

    /**
     * Completes a prompt whose answer is this tool's own bookkeeping, not the conversation.
     *
     * <p>The safety gate and the stand-in answerer ask the model questions of their own. Answered
     * through the ordinary path, every such response was filed into the session conversation as a
     * turn of a model it is not about, and a resumed run was handed them as its own prior words.
     * What a judge replied about one command's safety is nobody's conversational history.</p>
     *
     * <p>Everything else about the call is the ordinary path -- the retries, the composed prompts,
     * the measurement and the typed failures -- because a second policy for internal questions
     * would make them unaccountable the same way a second client would.</p>
     *
     * @param promptData the prompt to complete
     * @return the AI model's response, never null and never blank
     * @throws IllegalStateException when no AI client is available at all
     * @throws LLMException          when the completion call failed
     */
    public String completeUnrecorded(PromptData promptData) {
        return completeUnrecorded(null, promptData);
    }

    /**
     * The unrecorded completion, through a model of the caller's choosing.
     *
     * @param client     what to ask; {@code null} asks whichever model this tool is connected to
     * @param promptData the prompt to complete
     * @return the AI model's response, never null and never blank
     * @throws IllegalStateException when no client is named and none is available
     * @throws LLMException          when the completion call failed
     */
    public String completeUnrecorded(AIClient client, PromptData promptData) {
        return attemptCompletion(client, promptData, new HashMap<>(), Recording.UNRECORDED).text();
    }

    /**
     * Completes a prompt using the active AI client with lightweight validation.
     *
     * <p>Returns only what the model actually said. Any failure of the underlying call is raised as
     * an {@link LLMException} instead of being handed back as ordinary response text, so callers
     * can tell "the model replied" from "the call failed".</p>
     *
     * @param promptData the prompt to complete
     * @param parameters additional parameters for the model
     * @return the AI model's response, never null and never blank
     * @throws IllegalStateException when no AI client is available at all
     * @throws LLMException          when the completion call failed
     */
    public String complete(PromptData promptData, Map<String, Object> parameters) {
        return completeMeasured(promptData, parameters).text();
    }

    /**
     * Completes a prompt and hands back what saying it cost along with what was said.
     *
     * <p>The same call as {@link #complete(PromptData, Map)} -- the retries and the typed failures
     * are identical -- differing only in that the request's figures survive it, which spares every
     * caller that has to know what a run has spent from re-counting the characters it sent.</p>
     *
     * @param promptData the prompt to complete
     * @param parameters additional parameters for the model
     * @return what the model said and what saying it cost
     * @throws IllegalStateException when no AI client is available at all
     * @throws LLMException          when the completion call failed
     */
    public Completion completeMeasured(PromptData promptData, Map<String, Object> parameters) {
        return completeMeasured(null, promptData, parameters);
    }

    /**
     * Completes a prompt through a model of the caller's choosing rather than the active one.
     *
     * <p>The only thing this changes is who answers. The retries, the composed system prompt, the
     * measurement and the typed failures are the ones every other request gets: a second model
     * reached through a path of its own would be a second policy, and the first time the two
     * disagreed the run would be unaccountable for what it had actually spent.</p>
     *
     * <p>A request that names its own client does not need this tool to be connected to anything,
     * and deliberately does not fall back to the active model when the named one fails. A run that
     * handed its work to a stronger reasoner and was quietly answered by the weaker one it had
     * already given up on would report an escalation that never happened.</p>
     *
     * @param client     what to ask; {@code null} asks whichever model this tool is connected to
     * @param promptData the prompt to complete
     * @param parameters additional parameters for the model
     * @return what the model said and what saying it cost
     * @throws IllegalStateException when no client is named and none is available
     * @throws LLMException          when the completion call failed
     */
    public Completion completeMeasured(AIClient client, PromptData promptData,
                                       Map<String, Object> parameters) {
        return attemptCompletion(client, promptData, parameters,
                                 Recording.into(conversation.modelsTurns()));
    }

    /**
     * Completes a prompt with default parameters and hands back what saying it cost.
     *
     * @param promptData the prompt to complete
     * @return what the model said and what saying it cost
     */
    public Completion completeMeasured(PromptData promptData) {
        return completeMeasured(promptData, new HashMap<>());
    }

    /**
     * Completes a prompt through a named model with default parameters.
     *
     * @param client     what to ask; {@code null} asks whichever model this tool is connected to
     * @param promptData the prompt to complete
     * @return what the model said and what saying it cost
     */
    public Completion completeMeasured(AIClient client, PromptData promptData) {
        return completeMeasured(client, promptData, new HashMap<>());
    }

    /**
     * One full completion, including the backend's own retry policy.
     *
     * <p>Only a request that has not named its own model needs this tool to have chosen one, and
     * choosing one probes endpoints. A run that brought a model of its own would otherwise pay for
     * -- and report -- a provider search whose answer it was never going to use.</p>
     *
     * <p>What the caller did not say is filled in from what the user configured, here at the one
     * point all callers funnel through: almost every caller passes an empty map, and a backend
     * answering an empty map with a literal of its own is how three documented settings came to
     * change nothing.</p>
     *
     * @param chosen     the model to ask, or {@code null} to ask the active one
     * @param promptData the prompt to complete
     * @param parameters additional parameters for the model
     * @param recording  whether the reply belongs to the session conversation
     * @return the model's response, with the figures the request produced
     */
    private Completion attemptCompletion(AIClient chosen, PromptData promptData,
                                         Map<String, Object> parameters, Recording recording) {
        AIClient asked = chosen != null ? chosen : activeClient();
        if (asked == null) {
            throw noProviderIsReachable();
        }
        AiConfig ai       = handling.ai();
        CompletionAttempts     attempts = new CompletionAttempts(
                new Asked(asked, new TokenRatioFeedback(calibration, PromptSize.modelOf(chosen, ai))),
                composed(promptData), recording, handling.metrics());
        Completion answered = attempts.run(RequestSettings.filledIn(parameters, ai),
                                           handling.failures());
        if (attempts.carriesAttachment()) {
            // The model has now seen them, and the conversation carries what it said about them.
            conversation.attachments().delivered();
        }
        return answered;
    }

    /**
     * The request as it is sent: led by the operating principles, and carrying whatever the turn
     * brought with it.
     *
     * <p>Composed here rather than in each command: several commands send no system prompt of
     * their own at all, and a command added later would otherwise have to remember to include the
     * principles. An image dropped on the prompt has to reach the request built by whichever
     * command the line named, and no command composes one of its own; see
     * {@link PromptAttachments} for why the first request of the turn is the only one that carries
     * it.</p>
     *
     * @param promptData the prompt as the caller built it
     * @return the request to send
     */
    private PromptData composed(PromptData promptData) {
        PromptData request = promptData.withSystemPrompt(
                handling.principles().compose(promptData.getSystemPrompt()));
        List<PromptImage> pending = conversation.attachments().pending();
        if (!request.hasImages() && !pending.isEmpty()) {
            request = request.withImages(pending);
        }
        return request;
    }

    /**
     * The single report of an absent provider: the remedy is stated here, once, rather than
     * announced again during initialisation and once more by every caller.
     *
     * <p>Worded so it still reads correctly after a caller prefixes it -- ChatCommand reports this
     * as "Error analyzing request: &lt;message&gt;".</p>
     */
    private static IllegalStateException noProviderIsReachable() {
        String prefix = OutputRouter.getInstance().commandPrefix();
        return new IllegalStateException(
                "no AI provider is reachable; run '" + prefix + "login' to connect one,"
                + " or '" + prefix + "models select' to pick a model"
                + " ('--debug' records what each endpoint answered)");
    }

    /**
     * The model this tool is connected to, choosing one if nothing has yet.
     *
     * <h2>Why the choice and the read are one operation</h2>
     *
     * <p>Choosing is what {@code models select} and {@code login} change, and they change it from
     * the shell thread while a worker is in the middle of a request. Reading the field outside the
     * lock that writes it let a worker see a client chosen before the selection and keep using it
     * for the rest of its run -- a request billed to, and answered by, a provider the user had
     * already switched away from, with nothing to say it had happened.</p>
     *
     * <p>Chosen once: a choice that found no provider is not repeated until
     * {@link #resetActiveClient()} asks for it.</p>
     *
     * @return the active client, or {@code null} when no provider answered
     */
    private synchronized AIClient activeClient() {
        if (!initialized) {
            initialized  = true;
            activeClient = choice.choose();
        }
        return activeClient;
    }

    /**
     * Gets the active AI client.
     *
     * @return The active AI client
     */
    public AIClient getActiveClient() {
        return activeClient();
    }

    /** @return what the requests made through this service measured, the run's totals among it */
    public RequestMetricsRecorder metrics() {
        return handling.metrics();
    }

    /**
     * @return the pictures the person's current turn brought, which its first request carries;
     *         the shell attaches them when a line is sent
     */
    public PromptAttachments attachments() {
        return conversation.attachments();
    }

    /**
     * A client for another model of the configured provider, reached with the same account, for a
     * request that names its own model.
     *
     * @param model the model to ask
     * @return the client, or {@code null} when no provider is configured or it is not one this tool
     *         knows
     */
    public AIClient clientFor(String model) {
        return choice.forModel(model);
    }

    /**
     * Checks if any AI client is available.
     *
     * @return true if at least one client is available, false otherwise
     */
    public boolean isAvailable() {
        return activeClient() != null;
    }

    /**
     * Resets the active AI client, allowing for re-selection based on current availability.
     *
     * <p>Synchronized because this is the write half of the race described on {@link #activeClient()}:
     * {@code models select} calls it from the shell thread while workers are reading the same two
     * fields, and an unsynchronized write need never become visible to them at all.</p>
     */
    public synchronized void resetActiveClient() {
        this.activeClient = null;
        this.initialized  = false;
    }
}
