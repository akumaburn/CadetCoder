package com.eonmux.cadetcoder.ai.templates;

import com.eonmux.cadetcoder.logging.CadetLogger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The chat templates this tool can format a prompt in, by name.
 *
 * <p>Immutable once constructed, and so thread-safe: prompts are rendered from several worker
 * threads at once, and every template is registered before the constructor returns.</p>
 */
public final class ChatTemplateRegistry {
    private static final CadetLogger logger = CadetLogger.getLogger(ChatTemplateRegistry.class);

    private final Map<String, ChatTemplate> templates = new ConcurrentHashMap<>();
    private final ChatTemplate              defaultTemplate;

    /** Registers every built-in template, with ChatML as the default. */
    public ChatTemplateRegistry() {
        registerBuiltInTemplates();
        defaultTemplate = templates.get("chatml");
        logger.info("Initialized chat template registry with " + templates.size() + " templates");
    }

    private void registerBuiltInTemplates() {
        registerTemplate(new PlainTemplate());
        registerTemplate(new ChatMLTemplate());
        registerTemplate(new AlpacaTemplate());
        registerTemplate(new LlamaTemplate());
        registerTemplate(new Llama3Template());
        registerTemplate(new OpenChatTemplate());
        registerTemplate(new DeepseekTemplate());
        registerTemplate(new TekkenTemplate());
        registerTemplate(new IntelNeuralChatTemplate());
        registerTemplate(new AlpacaSystemTemplate());
        registerTemplate(new AdvancedChatMLTemplate());
    }

    private void registerTemplate(ChatTemplate template) {
        templates.put(template.getName().toLowerCase(), template);
        logger.debug("Registered chat template: " + template.getName());
    }

    /**
     * Get the default template.
     *
     * @return The default template
     */
    public ChatTemplate getDefaultTemplate() {
        return defaultTemplate;
    }

    /**
     * Get a template by name.
     *
     * @param name The template name (case-insensitive)
     * @return The template, or the default if not found
     */
    public ChatTemplate getTemplate(String name) {
        if (name == null || name.isEmpty()) {
            return defaultTemplate;
        }

        ChatTemplate template = templates.get(name.toLowerCase());
        if (template == null) {
            logger.warn("Template not found: " + name + ", using default");
            return defaultTemplate;
        }
        return template;
    }

    /**
     * Get all templates with their descriptions.
     *
     * @return Map of template names to descriptions
     */
    public Map<String, String> getTemplateDescriptions() {
        Map<String, String> descriptions = new LinkedHashMap<>();
        List<String>        names        = listTemplateNames();

        for (String name : names) {
            ChatTemplate template = templates.get(name);
            descriptions.put(name, template.getDescription());
        }

        return descriptions;
    }

    /**
     * List all available template names.
     *
     * @return Sorted list of template names
     */
    public List<String> listTemplateNames() {
        List<String> names = new ArrayList<>(templates.keySet());
        Collections.sort(names);
        return names;
    }

    /**
     * Check if a template exists.
     *
     * @param name The template name
     * @return true if the template exists
     */
    public boolean hasTemplate(String name) {
        return name != null && templates.containsKey(name.toLowerCase());
    }

    /**
     * Alpaca with the system prompt as plain text ahead of the exchange rather than as the
     * instruction.
     */
    private static final class AlpacaSystemTemplate extends AbstractChatTemplate {
        AlpacaSystemTemplate() {
            super("alpaca-system", "Alpaca format with system prompt in content");
        }

        @Override
        public String formatConversation(String systemPrompt, List<Message> messages) {
            StringBuilder prompt = new StringBuilder();
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                appendLine(prompt, systemPrompt);
                appendLine(prompt, "");
            }
            AlpacaTemplate.appendExchange(prompt, messages);
            return prompt.toString();
        }
    }
}
