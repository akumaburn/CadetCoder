package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.RequestSettings;
import com.eonmux.cadetcoder.ai.UberMode;
import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.ai.parsing.ParsedResponse;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.resume.ResumeBriefing;
import com.eonmux.cadetcoder.session.ResumedContext;
import com.eonmux.cadetcoder.session.TodoItem;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The first turn of a chat: the request put to the model, and the reply routed to where it belongs.
 *
 * <h2>Why the chat sends this turn itself</h2>
 *
 * <p>The executor sends every later turn, but the first one is where the request becomes a
 * conversation, and the reply to it is read at once: as the answer, as an action to run, as an
 * action the safety screen refused, or as a reply that has to be sent back for its format.</p>
 *
 * <h2>Why a request that never arrived is let out</h2>
 *
 * <p>An {@code LLMException} is not caught here. The request never reached the provider, so there
 * is nothing for the run to work from and every turn after this one fails the same way. Let out, it
 * ends the run through the executor's own handler, which reports it as unreachable rather than as
 * work that failed -- and that is the difference {@code loop} reads to stop rather than run its
 * remaining passes against a provider that has cut this account off.</p>
 *
 * <p>Not thread-safe: it belongs to one {@link ChatCommand}.</p>
 */
final class ChatFirstTurn {

    /**
     * How freely the model may word this reply. Low, because the reply has to parse as an action
     * block rather than read well: that is a requirement of the format, not a preference, so it is
     * not left to configuration. How LONG the reply may be is a preference, so it is left to
     * {@code ai.maxTokens} and not set here.
     */
    private static final double TEMPERATURE = 0.1;

    private final ChatCommand chat;

    /**
     * @param chat the machine this turn hands control back to
     */
    ChatFirstTurn(ChatCommand chat) {
        this.chat = chat;
    }

    /**
     * Puts the request to the model and acts on the reply.
     *
     * <p>The request is NOT echoed. It is already on screen: in the interactive shell the transcript
     * opens a result heading carrying it and echoes the submitted line under it, and on the command
     * line the user's own prompt line holds what they typed.</p>
     *
     * @param args    the command arguments, carried through re-entry
     * @param context the run's context
     * @return where the machine goes next
     */
    StepResult analyze(String[] args, ChatContext context) {
        if (chat.shouldInterrupt()) {
            return interrupted(context, "Request analysis");
        }
        String userRequest = context.getUserRequest();
        noteTheRequest(userRequest);
        String       systemPrompt = chat.buildSystemPrompt();
        String       request      = requestEntry(userRequest);
        List<String> transcript   = context.getTranscript().map(RunTranscript::entries)
                                               .orElseGet(this::detachedTranscript);
        String       userPrompt   = firstTurnPrompt(transcript, request);
        if (chat.shouldInterrupt()) {
            return interrupted(context, "AI request preparation");
        }
        long   started = chat.settings().ticker().nanos();
        String reply;
        try {
            reply = ask(systemPrompt, userPrompt, userRequest);
        } catch (IllegalStateException noModel) {
            return notAnalyzed(context, noModel);
        }
        record(transcript, request, reply);
        return actOn(args, context, reply, started);
    }

    /**
     * Records the turn before anything acts on the reply, so every route out of this step leaves the
     * turn in the transcript and the executor's next request begins with it.
     */
    private static void record(List<String> transcript, String request, String reply) {
        transcript.add(request);
        if (reply != null) {
            transcript.add(RunTranscript.replyEntry(reply));
        }
    }

    /** Records the request in the log. */
    private void noteTheRequest(String userRequest) {
        chat.logStep("Analyzing user request", "Request: " + userRequest);
        chat.addContext("userRequest", userRequest);
        chat.logStep("Building AI prompt for request analysis");
    }

    /**
     * The step's failure. Logged quietly: the failure returned is surfaced by the executor, so
     * reporting it here as well would print the same sentence twice.
     */
    private StepResult notAnalyzed(ChatContext context, RuntimeException e) {
        chat.logErrorQuietly("analyze_request", "Error analyzing request", e);
        return StepResult.failure("Error analyzing request: " + e.getMessage(), context.toMap());
    }

    /**
     * The transcript a run starts with, for a step that runs outside an executor.
     *
     * <p>The same entries {@link IterativeExecutor} seeds a run with, so the first request
     * reads the same either way. Nothing reads what is appended to it afterwards.</p>
     *
     * @return a new list
     */
    private List<String> detachedTranscript() {
        List<String> transcript = new ArrayList<>(ResumedContext.forSession(
                chat.settings().session().sessions(), chat.settings().ai(),
                chat.settings().model().budget()));
        transcript.addAll(chat.priorTranscript());
        return transcript;
    }

    /**
     * The transcript entry that puts the user's request to the model.
     *
     * @param userRequest the request as the user wrote it
     * @return the entry
     */
    private String requestEntry(String userRequest) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("User request: ").append(userRequest).append("\n\n");

        if (chat.isResuming()) {
            // What the interrupted run did is already in the transcript ahead of this entry.
            prompt.append(ResumeBriefing.CARRY_ON).append("\n");
        }

        prompt.append("Current directory: ").append(System.getProperty("user.dir")).append("\n");

        List<TodoItem> todos = chat.settings().session().store().getTodoList();
        if (!todos.isEmpty()) {
            prompt.append("\nCurrent todo list:\n");
            for (TodoItem todo : todos) {
                prompt.append("- [").append(todo.getStatus()).append("] ").append(todo.getContent()).append("\n");
            }
        }

        prompt.append("\nDetermine the appropriate actions to fulfill this request.");
        return prompt.toString();
    }

    /**
     * The first request of a chat: the transcript so far, then the user's request.
     *
     * <p>Rendered by {@link RunTranscript#render} from the same list the executor renders every
     * later request from, so the next request begins with exactly this text and a provider can serve
     * it from its cache. The transcript already opens with a resumed session's conversation and, for
     * a resumed run, with what that run did, so both lead the request rather than follow it.</p>
     */
    private static String firstTurnPrompt(List<String> transcript, String request) {
        List<String> sent = new ArrayList<>(transcript);
        sent.add(request);
        return RunTranscript.render(sent);
    }

    /**
     * The model's reply to the first turn.
     *
     * @throws IllegalStateException when no AI client is available at all
     */
    private String ask(String systemPrompt, String userPrompt, String userRequest) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put(RequestSettings.TEMPERATURE, TEMPERATURE);
        chat.logAIStart("chat-analysis", userPrompt, parameters);

        long   started  = chat.settings().ticker().nanos();
        String reply    = chat.settings().model().completions()
                              .complete(new PromptData(systemPrompt, userPrompt), parameters);
        long   duration = chat.settings().ticker().since(started).toMillis();

        chat.logAIComplete("chat-analysis", reply, duration);
        chat.logDebug("AI Response", String.format("REQUEST: %s", userRequest));
        chat.logDebug("AI Response", "MODEL: chat-analysis");
        chat.logDebug("AI Response", String.format("DURATION: %dms", duration));
        chat.logDebug("AI Response", String.format("RESPONSE_LENGTH: %d characters",
                                                   reply != null ? reply.length() : 0));
        chat.logDebug("AI Response", "=== AI RESPONSE START ===");
        chat.logDebug("AI Response", reply != null ? reply : "<null>");
        chat.logDebug("AI Response", "=== AI RESPONSE END ===");
        return reply;
    }

    /**
     * Routes the reply: the answer, the first action it proposes, a refusal, or a correction.
     *
     * <p>The marker is read before the reply is parsed. The prompt forbids an action in a
     * {@code SUCCESS:} reply, so action-like text in one is a quotation, and nothing in it runs.</p>
     */
    /**
     * @param started the ticker's reading when the request was put to the model
     */
    private StepResult actOn(String[] args, ChatContext context, String reply, long started) {
        if (chat.shouldInterrupt()) {
            return interrupted(context, "AI response processing");
        }
        if (ChatActions.carriesSuccessMarker(reply)) {
            return answered(context, reply);
        }
        chat.logStep("Parsing AI response for actions");
        ParsedResponse             parsed  = chat.parseResponseWithEngine(reply,
                                                                          context.getUserRequest());
        List<AIAction> actions = actionsIn(parsed, started);
        if (!actions.isEmpty()) {
            // See CompletionChallenge#capturePlan: the plan is filed on the first reply that
            // proposed work, or never.
            CompletionChallenge.capturePlan(context, reply, chat.settings().ai());
        }
        logParsing(parsed);
        String refused = RefusedAction.reason(parsed);
        if (refused != null) {
            chat.logWarning("Action parsing", "The safety screen refused the action: " + refused);
            return RefusedAction.tellTheModel(context, refused);
        }
        if (actions.isEmpty()) {
            return correctTheFormat(context, parsed, reply);
        }
        return runFirst(args, context, actions.get(0));
    }

    /** The actions a parse asks for; see {@link ChatActions#requestedBy}. */
    private List<AIAction> actionsIn(ParsedResponse parsed, long started) {
        List<AIAction> actions = ChatActions.requestedBy(parsed, chat);
        chat.logDataProcessing("Parse actions", "AIAction", actions.size(),
                               chat.settings().ticker().since(started).toMillis());
        return actions;
    }

    /**
     * A reply that opens with {@code SUCCESS:}: the answer, unless uber mode sends it back.
     *
     * <p>A claim that is sent back to be checked is not the answer yet, so nothing is printed on
     * that path.</p>
     */
    private StepResult answered(ChatContext context, String reply) {
        String     answer     = ChatActions.withoutThinking(reply);
        StepResult questioned = CompletionChallenge.questioning(context, answer,
                                                                chat.settings().ai(), chat.jobs());
        if (questioned != null) {
            chat.logStep("Completion questioned", String.format(
                    "Question %d of %d", context.getUberChecksPassed(), UberMode.questionCount()));
            return questioned;
        }
        chat.logStep("Conversational response",
                     "The reply opens with SUCCESS: -> returning the model's answer directly");
        OutputFormatter.println(answer);
        return StepResult.success("", context.toMap());
    }

    /** Records what the parser made of the reply, for the debug log. */
    private void logParsing(ParsedResponse parsed) {
        chat.logDebug("Parsing Details", String.format("Strategy: %s, Confidence: %.2f, Result: %s",
                parsed.getStrategyUsed(), parsed.getConfidence(), parsed.getResult()));
        if (parsed.hasWarnings()) {
            for (String warning : parsed.getWarnings()) {
                chat.logWarning("Parsing Warning", warning);
            }
        }
    }

    /**
     * A reply that carried neither an action nor the answer, sent back for its format.
     *
     * <p>A fallback-only parse is a format failure too. Succeeding with an empty result reports
     * "done" with nothing run, and running the guess runs a command nobody asked for.</p>
     */
    private StepResult correctTheFormat(ChatContext context, ParsedResponse parsed, String reply) {
        if (ChatActions.isFallbackOnly(parsed)) {
            chat.logWarning("Action parsing", String.format(
                    "No structured action found (strategy: %s, confidence: %.2f) and no SUCCESS marker"
                    + " -> requesting a format correction",
                    parsed.getStrategyUsed(), parsed.getConfidence()));
        }
        chat.logWarning("Action parsing", "AI response parsing failed with all strategies");
        if (FormatRetry.exhausted(context)) {
            return FormatRetry.giveUp(context, parsed, reply);
        }
        // The hint names what the parser tried and what went wrong, so the correction is about this
        // reply rather than a generic restatement of the format.
        return FormatRetry.askAgain(context, "Format error attempt", ChatActions.formatHint(parsed));
    }

    /** Runs the first action the reply proposed; one action per turn is the iterative contract. */
    private StepResult runFirst(String[] args, ChatContext context, AIAction action) {
        chat.logStep("Preparing to execute action",
                     String.format("Command: %s, Args: %s, Reason: %s",
                                   action.command(), action.argumentLine(),
                                   action.explanation()));
        chat.addContext("currentCommand", action.command());
        chat.addContext("currentAction", action.explanation());

        RefusedAction.noteAnActionRan(context);
        context.setCurrentAction(action);
        context.setStep("execute_single_action");
        return chat.executeStep(args, context.toMap(), null);
    }

    /** A run the user stopped while this turn was under way. */
    private StepResult interrupted(ChatContext context, String where) {
        chat.logStep(where, "Interrupted by user");
        return StepResult.interrupted("Command interrupted by user", context.toMap());
    }
}
