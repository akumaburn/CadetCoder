package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * Fetches a web page and has the AI answer a prompt about it, as a sequence of steps.
 *
 * <p>The steps are: settle the URL ({@link FetchAddress}), settle the prompt, confirm the fetch
 * where the configuration asks for that, fetch the page ({@link PageFetch}), and answer the prompt
 * and any follow-up questions ({@link PageAnalysis}). Each step is named in the context, so the
 * {@link IterativeExecutor} can stop for an answer between any two of them.</p>
 */
@Command (name = "webfetch", description = "Fetch a web page and answer a question about it")
public final class WebFetchCommand extends LoggingCommandSupport implements IterativeCommand, CommandRegistry.InterruptibleCommand, Callable<Integer> {

    // Default analysis prompt used when the caller supplies only a URL ("webfetch <url>"), so the
    // command succeeds non-interactively instead of dead-ending while waiting for a prompt.
    private static final String DEFAULT_PROMPT = "Summarize this page";
    @Parameters (index = "0", description = "The URL to fetch content from")
    private String url;
    @Parameters (index = "1..*", description = "The prompt to run on the fetched content")
    private       String[] promptParts;
    @Option (names = {"-t", "--timeout"}, description = "Timeout in seconds")
    private Integer  timeout = WebFetchOptions.DEFAULT_TIMEOUT;
    @Option (names = {"-f", "--force"}, description = "Force fetch without confirmation")
    private       boolean  force;

    private CommandRegistry.InterruptionContext interruptionContext;

    /** The model settings and permission modes the dialogue runs under. */
    private final ConversationSettings         conversation;
    /** The security settings, which say whether a fetch is confirmed first. */
    private final SecurityConfig security;

    /**
     * @param conversation the model settings and permission modes the dialogue runs under
     * @param security     the security settings, which say whether a fetch is confirmed first
     */
    public WebFetchCommand(ConversationSettings conversation, SecurityConfig security) {
        this.conversation = Objects.requireNonNull(conversation, "conversation");
        this.security     = Objects.requireNonNull(security, "security");
        this.analysis     = new PageAnalysis(this, conversation.model());
    }

    private final FetchAddress address  = new FetchAddress(this);
    private final PageAnalysis analysis;

    private final Map<String, IterativeStep> steps = Map.of(
            "initial", (args, context, reply) -> initial(args, context),
            "get_url", (args, context, reply) -> address.fromReply(context, reply),
            "confirm_placeholder_substitution",
            (args, context, reply) -> address.fromSubstitution(context, reply),
            "get_prompt", this::getPrompt,
            "confirm_fetch", (args, context, reply) -> confirmFetch(args, context),
            "await_confirmation", this::awaitConfirmation,
            "fetch_content", (args, context, reply) -> fetchContent(args, context),
            "process_content", (args, context, reply) -> analysed(context),
            "ask_follow_up", (args, context, reply) -> PageAnalysis.followUpWanted(context, reply),
            "get_follow_up", this::getFollowUp);

    /** The {@code process_content} step, which the page's analysis takes. */
    private StepResult analysed(Map<String, Object> context) {
        return analysis.analysed(context);
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /**
     * Whether the user has taken this fetch back.
     *
     * <p>The context was stored and never read, and nothing here ever asked. A fetch is the one
     * thing this tool does that can sit still for minutes on end: a socket read does not respond to
     * {@link Thread#interrupt()}, so a {@code webfetch} the user stopped went on dialling, following
     * redirects and printing at them for the whole of its timeout -- up to five more connections
     * after they had been told it had stopped.</p>
     */
    @Override
    public boolean shouldInterrupt() {
        return CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext);
    }

    /** What a fetch says when it is taken back, wherever it notices. */
    private static StepResult takenBack(Map<String, Object> context) {
        OutputFormatter.printWarning("Fetch interrupted by user request");
        return StepResult.interrupted("Fetch interrupted by user", context);
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String        step = (String) context.getOrDefault("step", "initial");
        IterativeStep next = steps.get(step);
        if (next == null) {
            return StepResult.failure("Unknown step: " + step, context);
        }
        return next.take(args, context, llmResponse);
    }

    /** Moves straight on to whatever step the context now names. */
    private StepResult advance(String[] args, Map<String, Object> context) {
        return executeStep(args, context, null);
    }

    private StepResult initial(String[] args, Map<String, Object> context) {
        if (args.length == 0) {
            return askForUrl(context);
        }
        FetchAddress.Checked target = address.given(args[0], context);
        if (target.refusal() != null) {
            return target.refusal();
        }
        WebFetchOptions parsed = WebFetchOptions.parse(args);
        if (parsed.error() != null) {
            OutputFormatter.printError(parsed.error());
            return StepResult.failure("Error: " + parsed.error(), context);
        }
        context.put("url", target.url());
        context.put("forceFlag", parsed.force());
        context.put("timeoutSec", parsed.timeoutSec());
        return withPrompt(args, context, target.url(), parsed.prompt());
    }

    /** Asks for the URL, or shows the usage when nobody is there to ask. */
    private StepResult askForUrl(Map<String, Object> context) {
        if (!InteractivePrompts.isOn()) {
            OutputFormatter.printError("No URL provided");
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
            return StepResult.failure("Error: No URL provided", context);
        }
        context.put("step", "get_url");
        return StepResult.continuing("No URL provided", context,
                "What URL would you like to fetch content from?");
    }

    /**
     * Settles the prompt of a fetch whose URL came in the arguments.
     *
     * <p>With none given, interactively one is asked for. Non-interactively the default ("Summarize
     * this page") is used, so "webfetch &lt;url&gt;" succeeds instead of dead-ending while waiting
     * for a prompt that will never arrive.</p>
     */
    private StepResult withPrompt(String[] args, Map<String, Object> context, String targetUrl,
                                  String prompt) {
        if (!prompt.isEmpty()) {
            context.put("prompt", prompt);
        } else if (InteractivePrompts.isOn()) {
            context.put("step", "get_prompt");
            return StepResult.continuing("URL: " + targetUrl, context, FetchAddress.ASK_FOR_PROMPT);
        } else {
            context.put("prompt", DEFAULT_PROMPT);
            OutputFormatter.printInfo("No prompt provided; using default: " + DEFAULT_PROMPT);
        }
        context.put("step", "confirm_fetch");
        return advance(args, context);
    }

    private StepResult getPrompt(String[] args, Map<String, Object> context, String reply) {
        if (reply == null || reply.trim().isEmpty()) {
            return StepResult.failure("No prompt provided, cancelled", context);
        }
        context.put("prompt", reply.trim());
        context.put("step", "confirm_fetch");
        return advance(args, context);
    }

    private StepResult confirmFetch(String[] args, Map<String, Object> context) {
        String urlToFetch = (String) context.get("url");
        if (urlToFetch == null) {
            OutputFormatter.printError("No URL found in context");
            return StepResult.failure("Error: no URL in context", context);
        }
        boolean forced = Boolean.TRUE.equals(context.get("forceFlag"));
        if (!forced && security.isRequireConfirmation()) {
            context.put("step", "await_confirmation");
            return StepResult.continuing("Security check", context,
                    "About to fetch content from: " + urlToFetch + "\nDo you want to continue? (yes/no)");
        }
        context.put("step", "fetch_content");
        return advance(args, context);
    }

    private StepResult awaitConfirmation(String[] args, Map<String, Object> context, String reply) {
        if (!FetchAddress.saidYes(reply)) {
            // Declined, not failed: nothing was fetched because the user said not to.
            return StepResult.interrupted("Fetch cancelled by user", context);
        }
        context.put("step", "fetch_content");
        return advance(args, context);
    }

    private StepResult fetchContent(String[] args, Map<String, Object> context) {
        String fetchUrl      = (String) context.get("url");
        int    timeoutMillis = millis((int) context.get("timeoutSec"));

        // Asked before the URL is dialled, not after: a fetch already taken back must not open a
        // connection at all.
        if (shouldInterrupt()) {
            return takenBack(context);
        }
        OutputFormatter.printInfo("Fetching content from: " + fetchUrl);
        PageFetch.Outcome outcome;
        try {
            outcome = new PageFetch(this, this::shouldInterrupt, timeoutMillis).fetch(fetchUrl);
        } catch (IOException | URISyntaxException | IllegalArgumentException e) {
            // A friendly, bounded message rather than the raw exception text; the full detail is
            // kept in the debug log.
            logError("Web fetch", "Failed to fetch or process " + fetchUrl, e);
            return StepResult.failure(
                    "Error: Failed to fetch or process: " + PageFetch.describe(e), context);
        }
        return switch (outcome.status()) {
            case TAKEN_BACK -> takenBack(context);
            case FAILED -> StepResult.failure(outcome.failure(), context);
            case FETCHED -> fetched(args, context, outcome.page());
        };
    }

    /**
     * A timeout in seconds as milliseconds.
     *
     * <p>Long arithmetic, clamped, so a large timeout does not overflow int when converted and
     * trigger a spurious "timeout can not be negative" failure.</p>
     */
    private static int millis(int seconds) {
        return (int) Math.min((long) seconds * 1000L, Integer.MAX_VALUE);
    }

    /** Says how much was fetched, records the page for the debug log, and goes on to analyse it. */
    private StepResult fetched(String[] args, Map<String, Object> context, PageFetch.Page page) {
        String fetchedContent = page.content();
        OutputFormatter.printSuccess("Fetched " + fetchedContent.length() + " characters");

        logDebug("Web Fetch", String.format("URL: %s", page.url()));
        logDebug("Web Fetch", String.format("RESPONSE_CODE: %d", page.responseCode()));
        logDebug("Web Fetch", String.format("CONTENT_LENGTH: %d characters", fetchedContent.length()));
        logDebug("Web Fetch", String.format("FETCH_DURATION: %dms", page.hopMillis()));
        logDebug("Web Fetch", "=== WEB CONTENT START ===");
        logDebug("Web Fetch", fetchedContent);
        logDebug("Web Fetch", "=== WEB CONTENT END ===");

        context.put("content", fetchedContent);
        context.put("step", "process_content");
        return advance(args, context);
    }

    private StepResult getFollowUp(String[] args, Map<String, Object> context, String reply) {
        if (reply == null || reply.trim().isEmpty()) {
            return StepResult.success("No follow-up question provided", context);
        }
        context.put("prompt", reply.trim());
        context.put("step", "process_content");
        return advance(args, context);
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (args.length == 0) {
            return "The user wants to fetch web content but didn't specify a URL. What URL should we fetch?";
        }
        // A URL is present. The prompt is optional: when omitted, the step machine supplies a
        // default ("Summarize this page") non-interactively or asks the user interactively. Returning
        // null here lets the executor drive the deterministic step flow instead of round-tripping to
        // the LLM just to obtain a prompt (which dead-ended "webfetch <url>" non-interactively).
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        // Always support iterative execution for better interaction
        return true;
    }

    /**
     * The picocli entry point.
     *
     * <p>The bound fields are turned back into an argument vector and run through {@link #execute}
     * and the one argument parser, {@link WebFetchOptions#parse}, so the two entry points cannot
     * diverge. {@link IterativeExecutor} reports anything a step throws, so nothing is caught
     * here; the command's log is completed either way.</p>
     */
    @Override
    public Integer call() {
        startCommandLogging("webfetch", new String[]{url != null ? url : "", promptParts != null ? String.join(" ", promptParts) : ""});
        int result = 1;
        try {
            List<String> args = WebFetchOptions.argv(url, promptParts, timeout);
            if (force) {
                args.add("-f");
            }
            result = execute(args.toArray(new String[0]));
            return result;
        } finally {
            completeCommandLogging(result);
        }
    }

    @Override
    public int execute(String[] args) {
        // Use iterative executor for better multi-step handling
        IterativeExecutor executor = new IterativeExecutor(conversation);
        return executor.execute(this, args);
    }

    @Override
    public String getUsage() {
        // The prompt is optional; when omitted, a default ("Summarize this page") is used.
        return "webfetch <url> [<prompt>] [-t|--timeout <seconds>] [-f|--force]";
    }
}
