package com.eonmux.cadetcoder.ai.request;

import com.eonmux.cadetcoder.ai.templates.ChatTemplate;
import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import com.eonmux.cadetcoder.ai.templates.LegacyTemplate;
import com.eonmux.cadetcoder.ai.templates.TemplatedConversation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One request to a model: its system and user prompts, how they are formatted, and the images it
 * carries.
 *
 * <p>Immutable: every {@code with...} method returns a copy.</p>
 */
public final class PromptData {
    private final String                 systemPrompt;
    private final String                 userPrompt;
    private final LegacyTemplate template; // Legacy template
    private final String                 chatTemplateName; // New chat template name

    /**
     * The images this request carries, in the order they were attached.
     *
     * <p>Kept beside the prompt rather than in it, because an image is not text on any wire that
     * takes one: each provider has its own place to put it, and only the backend building the body
     * knows which. What the text says about the image -- the file it came from, and what to do with
     * it -- is already in {@link #userPrompt}.</p>
     */
    private final List<PromptImage> images;

    /**
     * A request formatted by one of the {@link LegacyTemplate legacy templates}.
     *
     * @param systemPrompt the system prompt
     * @param userPrompt   the user prompt
     * @param template     the legacy template that formats it
     */
    public PromptData(String systemPrompt, String userPrompt, LegacyTemplate template) {
        this(systemPrompt, userPrompt, template, null);
    }

    /**
     * A request formatted by a legacy template or a chat template, whichever is named.
     *
     * @param systemPrompt     the system prompt
     * @param userPrompt       the user prompt
     * @param template         the legacy template, or {@code null}
     * @param chatTemplateName the chat template, or {@code null} for the configured one
     */
    public PromptData(String systemPrompt,
                      String userPrompt,
                      LegacyTemplate template,
                      String chatTemplateName) {
        this.systemPrompt     = systemPrompt;
        this.userPrompt       = userPrompt;
        this.template         = template;
        this.chatTemplateName = chatTemplateName;
        this.images           = List.of();
    }

    /** A copy of {@code original} carrying other prompts or images; the images are copied. */
    private PromptData(PromptData original, String systemPrompt, List<PromptImage> images) {
        this.systemPrompt     = systemPrompt;
        this.userPrompt       = original.userPrompt;
        this.template         = original.template;
        this.chatTemplateName = original.chatTemplateName;
        this.images           = images == null ? List.of() : List.copyOf(images);
    }

    /**
     * A request formatted by the named chat template.
     *
     * @param systemPrompt     the system prompt
     * @param userPrompt       the user prompt
     * @param chatTemplateName the chat template, or {@code null} for the configured one
     */
    public PromptData(String systemPrompt, String userPrompt, String chatTemplateName) {
        this(systemPrompt, userPrompt, null, chatTemplateName);
    }

    /**
     * A request formatted by the configured chat template.
     *
     * @param systemPrompt the system prompt
     * @param userPrompt   the user prompt
     */
    public PromptData(String systemPrompt, String userPrompt) {
        this(systemPrompt, userPrompt, null, null);
    }

    /** @return the system prompt */
    public String getSystemPrompt() {
        return systemPrompt;
    }

    /**
     * Returns a copy carrying a different system prompt, leaving this instance untouched.
     *
     * @param replacement the system prompt for the copy
     * @return a new {@code PromptData} with the same user prompt and template
     */
    public PromptData withSystemPrompt(String replacement) {
        return new PromptData(this, replacement, images);
    }

    /**
     * The images this request carries.
     *
     * @return the images, in the order they were attached; empty when it is text alone
     */
    public List<PromptImage> getImages() {
        return images;
    }

    /** @return whether this request carries anything a text-only backend cannot send */
    public boolean hasImages() {
        return !images.isEmpty();
    }

    /**
     * Returns a copy carrying these images, leaving this instance untouched.
     *
     * @param replacement the images for the copy; {@code null} or empty makes it text alone
     * @return a new {@code PromptData} with the same prompts and template
     */
    public PromptData withImages(List<PromptImage> replacement) {
        return new PromptData(this, systemPrompt, replacement);
    }

    /** @return the user prompt */
    public String getUserPrompt() {
        return userPrompt;
    }

    /** @return the legacy template, or {@code null} when a chat template formats the request */
    public LegacyTemplate getTemplate() {
        return template;
    }

    /** @return the chat template named for this request, or {@code null} for the configured one */
    public String getChatTemplateName() {
        return chatTemplateName;
    }

    @Override
    public int hashCode() {
        return Objects.hash(systemPrompt, userPrompt, template, chatTemplateName, images);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PromptData that)) {
            return false;
        }
        return Objects.equals(systemPrompt, that.systemPrompt) &&
               Objects.equals(userPrompt, that.userPrompt) &&
               template == that.template &&
               Objects.equals(chatTemplateName, that.chatTemplateName) &&
               images.equals(that.images);
    }

    /**
     * What the request holds, for a log line: the sizes of its two halves and the templates it
     * names, never its text, which can be a whole file.
     */
    @Override
    public String toString() {
        return "PromptData[system=" + lengthOf(systemPrompt) + " chars, user="
               + lengthOf(userPrompt) + " chars, template=" + template + ", chatTemplate="
               + chatTemplateName + ", images=" + images.size() + "]";
    }

    private static int lengthOf(String text) {
        return text == null ? 0 : text.length();
    }

    /**
     * The request as one string, as a client configured with a chat template formats it: through
     * the chat template it names, else the configured one, else the legacy template, else the two
     * prompts one after the other.
     *
     * @param templates          the chat templates a name is looked up in
     * @param configuredTemplate the chat template the client is configured with, or {@code null}
     * @return the formatted prompt
     */
    public String formattedWith(ChatTemplateRegistry templates, String configuredTemplate) {
        String templateName = chatTemplateName != null ? chatTemplateName : configuredTemplate;
        if (templateName != null) {
            ChatTemplate               chatTemplate = templates.getTemplate(templateName);
            List<ChatTemplate.Message> messages     = new ArrayList<>();
            messages.add(new ChatTemplate.Message("user", userPrompt));
            return chatTemplate.formatConversation(systemPrompt, messages);
        }

        // Fall back to the legacy template if no chat template is specified
        if (template != null) {
            TemplatedConversation conversation = new TemplatedConversation(template);
            conversation.setContext(systemPrompt);
            conversation.addUserTurn(userPrompt);
            return conversation.build();
        }

        // Default: just concatenate prompts
        return systemPrompt + "\n\n" + userPrompt;
    }

}
