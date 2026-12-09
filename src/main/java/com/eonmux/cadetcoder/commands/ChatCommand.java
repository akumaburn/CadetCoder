package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.UberMode;
import com.eonmux.cadetcoder.ai.parsing.ParsedResponse;
import com.eonmux.cadetcoder.ai.parsing.ResponseParsingEngine;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;
import com.eonmux.cadetcoder.prompts.TemplatePromptBuilder;
import com.eonmux.cadetcoder.resume.ResumeScope;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.util.ExitCode;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

import java.util.*;

/**
 * Default chat mode command that allows the AI to decide what steps to take
 * based on the user's request.
 *
 * <p>The steps of the conversation are taken by collaborators that each hold this command, because
 * every one of them hands control back to {@link #executeStep}: {@link ChatFirstTurn} puts the
 * request to the model, {@link ChatActionStep} runs the action it proposed, and
 * {@link ChatFollowUp} reads what the model said back.</p>
 *
 * <p>Not thread-safe: one instance drives one conversation at a time.</p>
 */
@Command (name = "chat", description = "Ask the AI for an explanation or a change")
public final class ChatCommand extends LoggingCommandSupport implements IterativeCommand, CommandRegistry.InterruptibleCommand, java.util.concurrent.Callable<Integer> {

    @Parameters (index = "0..*", description = "The chat request or question")
    private String[] requestParts;

    private final CommandRegistry commandRegistry;
    private CommandRegistry.InterruptionContext interruptionContext;
    private ResponseParsingEngine parsingEngine;

    private final ChatFirstTurn     firstTurn;
    private final ChatActionStep    actionStep;
    private final ChatFollowUp      followUp;
    private final Map<String, Step> steps;

    /** The interrupted chat this run carries on, or {@code null} for a new one. */
    private ChatResumption resumed;

    /** The settings each conversation with the model is held to. */
    private final ConversationSettings settings;
    /** What the model's actions are held to, and the worker count the command list states. */
    private final ActionRules          rules;

    /**
     * @param registry the registry the model's actions are dispatched through
     * @param settings the settings each conversation with the model is held to
     * @param rules    what the model's actions are held to
     */
    public ChatCommand(CommandRegistry registry, ConversationSettings settings, ActionRules rules) {
        this.commandRegistry = Objects.requireNonNull(registry, "registry");
        this.settings        = Objects.requireNonNull(settings, "settings");
        this.rules           = Objects.requireNonNull(rules, "rules");
        ActionPaths paths = new ActionPaths(this, rules.treeWalk(), rules.foundFiles());
        this.firstTurn  = new ChatFirstTurn(this);
        this.actionStep = new ChatActionStep(this, new ActionRun(this, paths, rules.safeguards()));
        this.followUp   = new ChatFollowUp(this, new ActionRecovery(this, rules.treeWalk(),
                                                                    rules.foundFiles()));
        this.steps      = steps();
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> contextAsMap, String llmResponse) {
        ChatContext context = ChatContext.fromMap(contextAsMap, this);
        String      step    = context.getStep() != null ? context.getStep() : "initial";
        Step        taken   = steps.get(step);
        return taken != null ? taken.take(args, context, llmResponse)
                             : StepResult.failure("Unknown step: " + step, context.toMap());
    }

    /** The steps of the conversation, by the name the context carries between them. */
    private Map<String, Step> steps() {
        return Map.of(
                "initial",               (args, context, reply) -> start(args, context),
                "get_request",           this::takeRequest,
                "analyze_request",       (args, context, reply) -> firstTurn.analyze(args, context),
                "format_retry",          followUp::afterACorrection,
                "clarify_request",       this::takeClarification,
                "execute_single_action", (args, context, reply) -> actionStep.runCurrentAction(context),
                "next_step",             followUp::afterAnAction,
                "handle_failure",        followUp::afterAFailure);
    }

    /** One step of the conversation. */
    @FunctionalInterface
    private interface Step {
        StepResult take(String[] args, ChatContext context, String reply);
    }

    /** The request as invoked, or a question for one when there is none. */
    private StepResult start(String[] args, ChatContext context) {
        String[] parts = requestIn(args);
        if (parts.length == 0) {
            context.setStep("get_request");
            // Left undeclared deliberately. This prompt IS aimed at a person -- there is no request
            // yet, so there is nothing for the model to work from -- but the established behaviour
            // routes it to the model, and changing that is a separate decision from stopping
            // command output being read as a question.
            return StepResult.continuing("No request provided", context.toMap(),
                    "What would you like me to help you with today?");
        }
        if (resumed != null) {
            context.setUserRequest(resumed.chat().request());
            context.setUberChecksPassed(resumed.chat().uberChecksPassed());
            return analyze(args, context);
        }
        String userRequest = String.join(" ", parts);
        // Recorded here, where the user's ACTUAL words are still separable from the prompt they get
        // rendered into, so a resumed session restores an exchange rather than a list of answers
        // with no questions.
        settings.session().store().addUserRequest(userRequest);
        context.setUserRequest(userRequest);
        return analyze(args, context);
    }

    /** The request, when it had to be asked for. */
    private StepResult takeRequest(String[] args, ChatContext context, String reply) {
        if (reply != null && !reply.trim().isEmpty()
            && !reply.trim().equalsIgnoreCase("no request provided")) {
            context.setUserRequest(reply.trim());
            return analyze(args, context);
        }
        return StepResult.failure("No request provided, chat cancelled", context.toMap());
    }

    /** The request restated, when the model asked for it to be made clearer. */
    private StepResult takeClarification(String[] args, ChatContext context, String reply) {
        if (reply != null && !reply.trim().isEmpty()) {
            context.setUserRequest(reply.trim());
            return analyze(args, context);
        }
        return StepResult.failure("No clarification provided, chat cancelled", context.toMap());
    }

    /** Moves the machine to the analysis of the request it now holds. */
    private StepResult analyze(String[] args, ChatContext context) {
        context.setStep("analyze_request");
        return executeStep(args, context.toMap(), null);
    }

    /** @return the request's words: the arguments when there are any, else the bound parameters */
    private String[] requestIn(String[] args) {
        if (args != null && args.length > 0) {
            return args;
        }
        return requestParts != null ? requestParts : new String[0];
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (requestIn(args).length == 0) {
            return "The user wants to chat but didn't specify what they need help with. What should we help them with?";
        }
        return null;
    }

    /**
     * No executor-level announcement.
     *
     * <p>The transcript already opens a result heading titled with the submitted line, and the shell
     * echoes that line verbatim underneath it. An announcement here would put the request on screen
     * a third time.</p>
     */
    @Override
    public String getRunTitle(String[] args) {
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        return true;
    }

    /**
     * Follow-up turns must be held to the SAME contract as the first turn. The first turn uses
     * {@link #buildSystemPrompt()} (the catalog-aware chat system prompt) via {@code analyze_request},
     * but the executor drives every subsequent turn. Returning the same system prompt here makes
     * {@link IterativeExecutor} use the catalog/format-aware prompt on every follow-up LLM call, so the
     * model keeps emitting valid {@code ACTION_START/ACTION_END} blocks with real catalog commands
     * instead of improvising shell-isms (e.g. {@code cat}) or a bare {@code ACTION} header that parse to
     * nothing and cause the loop to declare success without doing the work.
     */
    @Override
    public String getIterativeSystemPrompt() {
        return buildSystemPrompt();
    }

    /**
     * The chat's system prompt.
     *
     * <p>The prompt opens with the shared command list, which the agent loops open with too, so a
     * provider can serve it from its cache whichever loop ran last. See {@link CommandCatalog}.</p>
     *
     * <p>The uber-mode directive is appended last so it qualifies the completion contract above it
     * rather than being qualified by it. It is empty unless the mode is on, so the prompt -- and
     * with it the cacheable prefix every turn of a run shares -- is untouched the rest of the
     * time.</p>
     *
     * @return the prompt
     */
    String buildSystemPrompt() {
        PromptTemplateEngine prompts = settings.model().prompts();
        return UberMode.applyTo(CommandCatalog.promptBlock(CommandCatalog.forThisAgent(rules.workers()))
                                + "\n\n"
                                + TemplatePromptBuilder.chat(prompts)
                                    .with("available_commands", CommandCatalog.LISTED_ABOVE)
                                    .build(),
                                settings.ai(), prompts);
    }

    /** @return the settings each conversation with the model is held to */
    ConversationSettings settings() {
        return settings;
    }

    /** @return the session's background jobs, which a claim that the work is done is asked about */
    JobRegistry jobs() {
        return settings.session().background().jobs();
    }

    /** @return whether this run carries on an interrupted one */
    boolean isResuming() {
        return resumed != null;
    }

    @Override
    public List<String> priorTranscript() {
        return resumed == null ? List.of() : resumed.priorTranscript();
    }

    /**
     * Carries on an interrupted chat.
     *
     * @param chat     what the chat had done
     * @param briefing what the run is told about the interrupt, beyond its own record
     * @return the exit code
     */
    public int resume(ResumePoint.Chat chat, String briefing) {
        this.resumed = new ChatResumption(chat, briefing);
        try {
            return execute(new String[] {chat.request()});
        } finally {
            this.resumed = null;
        }
    }

    /**
     * Parses a follow-up LLM response with the multi-tier {@link ResponseParsingEngine}, the same
     * pipeline used for the initial {@code analyze_request} step. Centralizing parsing here keeps the
     * confidence/validation/security logic and the conversational fast-path identical across turns.
     *
     * @param aiResponse  the raw LLM response for this turn
     * @param userRequest the originating user request (for parsing context)
     * @return the engine's {@link ParsedResponse}; never null
     */
    ParsedResponse parseResponseWithEngine(String aiResponse, String userRequest) {
        if (parsingEngine == null) {
            parsingEngine = new ResponseParsingEngine(commandRegistry.getCommands().keySet(),
                                                      rules.safeguards(), settings.ticker());
        }
        return parsingEngine.parseResponse(aiResponse, userRequest);
    }

    /** @return the registry the model's actions are dispatched through */
    CommandRegistry registry() {
        return commandRegistry;
    }

    @Override
    public Integer call() throws Exception {
        return execute(requestParts);
    }

    @Override
    public int execute(String[] args) {
        // A run that throws is reported by the registry it was dispatched from; its log still ends.
        int result = 1;
        try {
            startCommandLogging("chat", args);
            logStep("Initializing iterative chat execution");
            result = executeIteratively(args);
            return result;
        } finally {
            completeCommandLogging(result);
        }
    }

    /**
     * Runs the conversation through the executor, and files it to be resumed when it was cut short.
     *
     * <p>A run cut off from the model is worth carrying on only when it did something.</p>
     */
    private int executeIteratively(String[] args) {
        IterativeExecutor executor = new IterativeExecutor(settings);
        logStep("Starting iterative execution");
        try (ResumeScope scope = ResumeScope.open(settings.session().store(),
                                                  settings.session().background())) {
            int              result = executor.execute(this, args);
            ResumePoint.Chat done   = ChatResumption.progress(resumed, executor.contextAtEnd(),
                                                              args, this);
            if (result == ExitCode.INTERRUPTED
                || result == ExitCode.UNREACHABLE && !done.transcript().isEmpty()) {
                scope.stopped(ResumePoint.chat(args == null ? List.of() : Arrays.asList(args), done,
                                               settings.clock()));
            }
            return result;
        }
    }

    @Override
    public String getUsage() {
        return "chat \"<request>\"\n"
             + "  The command name is optional: anything that is not a command name is sent here.";
    }
}
