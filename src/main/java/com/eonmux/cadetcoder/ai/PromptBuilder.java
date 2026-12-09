package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.templates.LegacyTemplate;
import com.eonmux.cadetcoder.ai.templates.TemplatedConversation;
import com.eonmux.cadetcoder.context.ProjectContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds prompts for AI models with templates and token budget management.
 *
 * <p>Not thread-safe: a builder is filled in and read by the one command that made it.</p>
 */
public final class PromptBuilder implements Comparable<PromptBuilder> {

    private final String              commandType;
    private final List<String>        codeFiles      = new ArrayList<>();
    /** Each code file's block as it goes in the prompt, by name, for files the line cut left whole. */
    private final Map<String, String> wholeCodeFiles = new HashMap<>();
    /** The names of every code file added. */
    private final Set<String>         codeFileNames  = new HashSet<>();
    private final List<String>        contextFiles   = new ArrayList<>();
    private final Map<String, Object> parameters     = new HashMap<>();
    private final String                customSystemPrompt;
    private final String                customSystemReminder;
    private final TemplatedConversation conversation;
    private final PromptSettings        settings;
    private       int                   tokenBudget;

    /**
     * Creates a builder whose system prompt is the caller's own.
     *
     * @param commandType          the type of command, which opens the request
     * @param customSystemPrompt   the system prompt, or {@code null} for the command's own
     * @param customSystemReminder a line after it, or {@code null}
     * @param settings             the model's settings and how much of a file a prompt shows
     */
    public PromptBuilder(String commandType, String customSystemPrompt, String customSystemReminder,
                         PromptSettings settings) {
        this.commandType          = commandType;
        this.customSystemPrompt   = customSystemPrompt;
        this.customSystemReminder = customSystemReminder;
        this.settings             = settings;
        // The INPUT budget: the window less the room the reply needs, which is what every loop
        // measures its prompt against.
        this.tokenBudget          = settings.model().budget().tokens(settings.ai());
        this.conversation         = new TemplatedConversation(LegacyTemplate.forChatTemplate(
                settings.ai().getChatTemplate()));
    }

    /**
     * Creates a new PromptBuilder for a specific command type
     *
     * @param commandType The type of command (analyze, explain, suggest, refactor)
     * @param settings    the model's settings and how much of a file a prompt shows
     */
    public PromptBuilder(String commandType, PromptSettings settings) {
        this(commandType, null, null, settings);
    }

    /**
     * Adds a primary code file to the prompt
     *
     * @param filename The filename
     * @param content  The file content
     * @return This PromptBuilder for chaining
     */
    public PromptBuilder addCodeFile(String filename, String content) {
        String formatted = CodeFileBlock.format(filename, content, settings.linesPerFile());
        codeFiles.add(formatted);
        codeFileNames.add(filename);
        if (CodeFileBlock.showsAllOf(filename, content, settings.linesPerFile())) {
            wholeCodeFiles.put(filename, formatted);
        }
        return this;
    }

    /**
     * @param filename a file's name as it was added
     * @return whether a code file of that name was added
     */
    public boolean hasCodeFile(String filename) {
        return codeFileNames.contains(filename);
    }

    /**
     * Whether a prompt this builder made shows a code file whole.
     *
     * <p>A file can lose its end twice: to the line allowance when it is added, and to the budget
     * when the prompt is cut. A model shown part of a file has not read it in the sense an edit
     * needs, so a caller that records what the model has seen asks this of the prompt it sent.</p>
     *
     * @param filename the file's name as it was added
     * @param prompt   the user prompt that was built
     * @return whether the whole file is in {@code prompt}
     */
    public boolean showsWhole(String filename, String prompt) {
        String formatted = wholeCodeFiles.get(filename);
        return formatted != null && prompt != null && prompt.contains(formatted);
    }

    /**
     * Adds a context file to the prompt
     *
     * @param filename The filename
     * @param content  The file content
     * @return This PromptBuilder for chaining
     */
    public PromptBuilder addContextFile(String filename, String content) {
        contextFiles.add(CodeFileBlock.format(filename, content, settings.linesPerFile()));
        return this;
    }

    /**
     * Sets a parameter for the AI model
     *
     * @param key   The parameter key
     * @param value The parameter value
     * @return This PromptBuilder for chaining
     */
    public PromptBuilder setParameter(String key, Object value) {
        parameters.put(key, value);
        return this;
    }

    /**
     * Sets the token budget for the whole prompt, the system half included.
     *
     * @param tokenBudget the budget in tokens
     * @return this builder, for chaining
     */
    public PromptBuilder setTokenBudget(int tokenBudget) {
        this.tokenBudget = tokenBudget;
        return this;
    }

    /**
     * Builds the user prompt for a request, cut to the budget.
     *
     * <p>The request, the project context and the code files come first, and {@code details} last.
     * The cut takes the end, so the details are what is given up first.</p>
     *
     * @param request what was asked for
     * @param details further context, such as search results; may be {@code null} or empty
     * @return the user prompt
     */
    public String buildPrompt(String request, String details) {
        String userPrompt = buildUserPrompt(request);
        if (details != null && !details.isEmpty()) {
            userPrompt += "\nCONTEXT DETAILS:\n" + details;
        }
        return budget().cut(userPrompt, opening(request).length());
    }

    /**
     * Builds the system prompt based on the command type
     *
     * @return The system prompt
     */
    public String buildSystemPrompt() {
        if (customSystemPrompt != null && !customSystemPrompt.isEmpty()) {
            return customSystemPrompt + "\n" + (customSystemReminder != null ? customSystemReminder : "");
        }
        return CommandPrompt.of(commandType).systemPrompt();
    }

    /**
     * The start of the user prompt: what kind of help is asked for, and the request itself.
     *
     * <p>A cut to the budget never goes into it. Without the request the prompt asks the model
     * for nothing, and a reply to nothing is not a smaller failure than a refusal.</p>
     *
     * @param request what was asked for
     * @return the opening, ending in a blank line
     */
    private String opening(String request) {
        return "I need help with the following code " + CommandPrompt.of(commandType).opening()
               + "\n\n" + (request == null ? "" : request) + "\n\n";
    }

    /**
     * Builds the user prompt with code files and context
     *
     * @param request what was asked for
     * @return The user prompt
     */
    public String buildUserPrompt(String request) {
        StringBuilder prompt = new StringBuilder(opening(request));

        // Where the work stands, when the user asked to be told; a few lines, so it goes before
        // anything that can be crowded out.
        prompt.append(settings.project().repository().forPrompt());

        // Project context, bounded so it cannot crowd out the code.
        ProjectContext projectContext = settings.project().context().get();
        if (projectContext.hasProjectContext()) {
            prompt.append("PROJECT CONTEXT:\n");
            prompt.append(budget().boundProjectContext(projectContext.getProjectContext()))
                  .append("\n\n");
        }

        appendFiles(prompt, "PRIMARY CODE FILES:\n", codeFiles);
        if (!contextFiles.isEmpty()) {
            appendFiles(prompt, "CONTEXT FILES:\n", contextFiles);
        }
        return prompt.toString();
    }

    private static void appendFiles(StringBuilder prompt, String heading, List<String> files) {
        prompt.append(heading);
        for (String file : files) {
            prompt.append(file).append("\n\n");
        }
    }

    /** @return what the user half may spend, given the budget and the system half as they stand */
    private UserPromptBudget budget() {
        return new UserPromptBudget(tokenBudget,
                                    settings.model().principles().compose(buildSystemPrompt()),
                                    settings.ai(), settings.model().budget().size());
    }

    /**
     * Builds the complete prompt for AI processing.
     *
     * @return The complete prompt
     */
    public PromptData buildCompletePromptData() {
        return buildCompletePromptData("");
    }

    /**
     * Builds the complete prompt for AI processing.
     *
     * @param request what was asked for
     * @return The complete prompt
     */
    public PromptData buildCompletePromptData(String request) {
        String systemPrompt = buildSystemPrompt();
        String userPrompt   = budget().cut(buildUserPrompt(request), opening(request).length());
        String chatTemplateName = settings.ai().getChatTemplate();
        return new PromptData(systemPrompt, userPrompt, conversation.template(), chatTemplateName);
    }

    @Override
    public int hashCode() {
        return conversation.hashCode();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        return conversation.equals(((PromptBuilder) o).conversation);
    }

    /** @return the system half the legacy templates frame, or {@code null} when none was given */
    public String getContext() {
        return conversation.context();
    }

    /** @return the legacy template the dialogues are formatted with */
    public LegacyTemplate getTemplate() {
        return conversation.template();
    }

    @Override
    public int compareTo(PromptBuilder that) {
        return Comparator.nullsFirst(Comparator.<String>naturalOrder())
                         .compare(this.getContext(), that.getContext());
    }

    /**
     * @param context the system half the legacy templates frame
     * @return this builder, for chaining
     */
    public PromptBuilder withContext(String context) {
        conversation.setContext(context);
        return this;
    }

    /**
     * @param message a user turn, in the order the turns were taken
     * @return this builder, for chaining
     */
    public PromptBuilder addUserDialogue(String message) {
        conversation.addUserTurn(message);
        return this;
    }

    /**
     * @param message an assistant turn, in the order the turns were taken
     * @return this builder, for chaining
     */
    public PromptBuilder addSystemDialogue(String message) {
        conversation.addAssistantTurn(message);
        return this;
    }

    /**
     * @param template the legacy template to format with
     * @return this builder, for chaining
     */
    public PromptBuilder usingTemplate(LegacyTemplate template) {
        conversation.setTemplate(template);
        return this;
    }

    /**
     * Frames one input the way the template frames a user turn that the model answers next.
     *
     * @param input the input
     * @return the framed input
     */
    public String prepareInput(String input) {
        return conversation.prepareInput(input);
    }

    /**
     * Formats the context and the dialogues in the legacy template.
     *
     * @return the formatted prompt
     */
    public String build() {
        return conversation.build();
    }
}
