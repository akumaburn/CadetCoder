package com.eonmux.cadetcoder.prompts;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A fluent builder for constructing prompts with variable substitution.
 *
 * <p>Not thread-safe: a builder is filled in and built by one caller.</p>
 */
public final class TemplatePromptBuilder {
    private final String               promptName;
    private final Map<String, String>  variables = new HashMap<>();
    private final PromptTemplateEngine templateEngine;

    /**
     * @param templateEngine the engine the template is read from
     * @param promptName     the prompt to build, as the template engine names it
     */
    public TemplatePromptBuilder(PromptTemplateEngine templateEngine, String promptName) {
        this.promptName     = promptName;
        this.templateEngine = Objects.requireNonNull(templateEngine, "templateEngine");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code chat} prompt
     */
    public static TemplatePromptBuilder chat(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "chat");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code edit} prompt
     */
    public static TemplatePromptBuilder edit(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "edit");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code analyze} prompt
     */
    public static TemplatePromptBuilder analyze(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "analyze");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code explain} prompt
     */
    public static TemplatePromptBuilder explain(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "explain");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code suggest} prompt
     */
    public static TemplatePromptBuilder suggest(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "suggest");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code refactor} prompt
     */
    public static TemplatePromptBuilder refactor(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "refactor");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code agent} prompt
     */
    public static TemplatePromptBuilder agent(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "agent");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code webfetch} prompt
     */
    public static TemplatePromptBuilder webFetch(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "webfetch");
    }

    /**
     * @param engine the engine the template is read from
     * @return a builder for the {@code websearch} prompt
     */
    public static TemplatePromptBuilder webSearch(PromptTemplateEngine engine) {
        return new TemplatePromptBuilder(engine, "websearch");
    }

    /**
     * Add a variable substitution.
     *
     * @param name  The variable name (without curly braces)
     * @param value The value to substitute
     * @return This builder for chaining
     */
    public TemplatePromptBuilder with(String name, String value) {
        if (name != null && value != null) {
            variables.put(name, value);
        }
        return this;
    }

    /**
     * Add multiple variables at once.
     *
     * @param vars Map of variable names to values
     * @return This builder for chaining
     */
    public TemplatePromptBuilder withAll(Map<String, String> vars) {
        if (vars != null) {
            variables.putAll(vars);
        }
        return this;
    }

    /**
     * Build the final prompt with all substitutions applied.
     *
     * @return The processed prompt text
     */
    public String build() {
        return templateEngine.getPrompt(promptName, variables);
    }

    /**
     * Get the raw template without substitutions.
     *
     * @return The raw template text
     */
    public String getRawTemplate() {
        return templateEngine.getRawPrompt(promptName);
    }
}