package com.eonmux.cadetcoder.prompts;

import com.eonmux.cadetcoder.logging.CadetLogger;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A template engine for managing and customizing AI prompts.
 * Allows users to override default prompts with custom templates.
 *
 * <p>The user's prompt directory is created, and the shipped templates copied into it as examples,
 * the first time the engine is used rather than when it is built: a run that never reads a prompt
 * leaves the base directory as it found it.</p>
 *
 * <p>Thread-safe: one instance serves every worker thread, the template cache is concurrent, the
 * directory is prepared once under this object's monitor, and the rest of its state is fixed at
 * construction.</p>
 */
public final class PromptTemplateEngine {
    private static final CadetLogger logger               = CadetLogger.getLogger(PromptTemplateEngine.class);
    private static final Pattern     VARIABLE_PATTERN     = Pattern.compile("\\{\\{\\s*(\\w+)\\s*\\}\\}");
    private static final String      USER_PROMPT_DIR_NAME = "prompts";

    /**
     * Loaded templates, keyed by prompt name.
     *
     * <p>Concurrent because one engine is read on every LLM completion, from every worker thread,
     * and cleared from the shell thread by {@code prompt reload}. As a plain {@code HashMap} read
     * with {@code containsKey} followed by {@code get}, a racing write could make the pair
     * disagree: the key present and the value null, which {@code substituteVariables} passes
     * straight through, so that request would go to the provider with no system prompt at all --
     * no operating principles, and a broken cacheable prefix.</p>
     */
    private final Map<String, String> promptCache  = new java.util.concurrent.ConcurrentHashMap<>();
    private final Path                userPromptDir;
    private final ObjectMapper        objectMapper = new ObjectMapper();

    /** Whether the user's prompt directory has been prepared; guarded by this object's monitor. */
    private boolean prepared;

    /**
     * An engine over the user's prompts under a base directory; nothing is read or written yet.
     *
     * @param baseDir the configured base directory, which holds the user's {@code prompts}
     */
    public PromptTemplateEngine(Path baseDir) {
        this.userPromptDir = Objects.requireNonNull(baseDir, "baseDir").resolve(USER_PROMPT_DIR_NAME);
    }

    /**
     * The user's prompt directory, created with the shipped templates beside it as examples the
     * first time anything asks.
     */
    private synchronized Path userPrompts() {
        if (!prepared) {
            prepared = true;
            try {
                if (!Files.exists(userPromptDir)) {
                    Files.createDirectories(userPromptDir);
                }
                copyDefaultPromptsToUserDir();
            } catch (IOException e) {
                logger.error("Failed to create prompt directory", e);
            }
        }
        return userPromptDir;
    }

    /** Writes each shipped template beside the user's overrides as an {@code .example} file. */
    private void copyDefaultPromptsToUserDir() {
        for (String promptName : ShippedPrompts.NAMES) {
            String promptFile = promptName + ".json";
            try {
                Path userFile = userPromptDir.resolve(promptFile + ".example");
                if (!Files.exists(userFile)) {
                    String content = ShippedPrompts.document(promptFile);
                    if (content != null) {
                        Files.writeString(userFile, content, StandardCharsets.UTF_8);
                        logger.info("Created example prompt file: " + userFile);
                    }
                }
            } catch (IOException e) {
                logger.warn("Failed to copy default prompt: " + promptFile + " - " + e.getMessage());
            }
        }
    }

    /**
     * Get a prompt template by name, with variable substitution.
     * First checks user overrides, then falls back to defaults.
     *
     * @param promptName The name of the prompt (e.g., "chat", "edit")
     * @param variables  Variables to substitute in the template
     * @return The processed prompt text
     */
    public String getPrompt(String promptName, Map<String, String> variables) {
        String template = loadPromptTemplate(promptName);
        return substituteVariables(template, variables);
    }

    private String loadPromptTemplate(String promptName) {
        // One read, so there is no window between "is it there" and "what is it".
        String cacheKey = "prompt:" + promptName;
        String cached   = promptCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        String template = userOverride(promptName);
        if (template == null) {
            template = shippedTemplate(promptName);
        }

        // putIfAbsent rather than computeIfAbsent: loading reads files, and doing that inside the
        // map's mapping function holds a bin lock across I/O. Two threads racing here both load the
        // same immutable template, which costs one redundant read and nothing else.
        if (template == null) {
            logger.warn("No prompt template found for: " + promptName);
            return "No template found for prompt: " + promptName;
        }
        promptCache.putIfAbsent(cacheKey, template);
        return template;
    }

    /** The user's own template for a prompt, or {@code null} when there is none to be read. */
    private String userOverride(String promptName) {
        Path userPromptFile = userPrompts().resolve(promptName + ".json");
        if (!Files.exists(userPromptFile)) {
            return null;
        }
        try {
            String template = parseUserPrompt(Files.readString(userPromptFile, StandardCharsets.UTF_8));
            logger.info("Loaded user prompt override: " + promptName);
            return template;
        } catch (IOException e) {
            logger.error("Failed to load user prompt: " + promptName, e);
            return null;
        }
    }

    /** The template that ships with the tool, or {@code null} when it ships none by that name. */
    private String shippedTemplate(String promptName) {
        String jsonContent = ShippedPrompts.document(promptName + ".json");
        return jsonContent == null ? null : parseShippedPrompt(jsonContent);
    }

    private String substituteVariables(String template, Map<String, String> variables) {
        if (template == null || variables == null || variables.isEmpty()) {
            return template;
        }

        StringBuilder result  = new StringBuilder();
        Matcher       matcher = VARIABLE_PATTERN.matcher(template);

        while (matcher.find()) {
            String varName     = matcher.group(1);
            String replacement = variables.getOrDefault(varName, "{{" + varName + "}}");
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);

        return result.toString();
    }

    /** The template in a prompt document the user wrote; a content path is looked for beside it first. */
    private String parseUserPrompt(String jsonContent) {
        return PromptDocument.templateIn(jsonContent, this::userOrShippedContent);
    }

    /** The template in a prompt document that ships with the tool. */
    private String parseShippedPrompt(String jsonContent) {
        return PromptDocument.templateIn(jsonContent, ShippedPrompts::content);
    }

    /** Content a user's prompt names: from the user's directory when it is there, else shipped. */
    private String userOrShippedContent(String contentPath) {
        Path userContentFile = userPrompts().resolve(contentPath);
        if (Files.exists(userContentFile)) {
            try {
                return Files.readString(userContentFile, StandardCharsets.UTF_8);
            } catch (IOException e) {
                logger.error("Failed to load user prompt content from: " + userContentFile, e);
            }
        }
        return ShippedPrompts.content(contentPath);
    }

    /**
     * Get a prompt template without variable substitution.
     *
     * @param promptName The name of the prompt
     * @return The raw template text
     */
    public String getRawPrompt(String promptName) {
        return loadPromptTemplate(promptName);
    }

    /**
     * Clear the prompt cache to force reloading of templates.
     */
    public void clearCache() {
        promptCache.clear();
        logger.info("Prompt template cache cleared");
    }

    /**
     * List all available prompt templates (both default and user overrides).
     *
     * @return Map of prompt names to their sources ("default" or "user")
     */
    public Map<String, String> listAvailablePrompts() {
        Map<String, String> prompts = new HashMap<>();

        for (String prompt : ShippedPrompts.NAMES) {
            prompts.put(prompt, "default");
        }

        // Closed: Files.list keeps the directory handle open until the stream is, and this is
        // called whenever prompts are listed.
        try (java.util.stream.Stream<java.nio.file.Path> entries = Files.list(userPrompts())) {
            entries.filter(path -> path.toString().endsWith(".json"))
                   .forEach(path -> {
                       String filename   = path.getFileName().toString();
                       String promptName = filename.substring(0, filename.length() - 5);
                       prompts.put(promptName, "user");
                   });
        } catch (IOException e) {
            logger.error("Failed to list user prompts", e);
        }

        return prompts;
    }

    /**
     * Save a custom prompt template.
     *
     * @param promptName The name of the prompt
     * @param content    The prompt content
     * @param metadata   Optional metadata about the prompt
     * @throws IOException if the prompt file cannot be written
     */
    public void saveCustomPrompt(String promptName, String content, Map<String, String> metadata) throws IOException {
        ObjectNode promptNode = objectMapper.createObjectNode();
        promptNode.put("name", promptName);
        promptNode.put("content", content);
        promptNode.put("version", "1.0");

        if (metadata != null) {
            ObjectNode metaNode = objectMapper.createObjectNode();
            metadata.forEach(metaNode::put);
            promptNode.set("metadata", metaNode);
        }

        String json       = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(promptNode);
        Path   promptFile = userPrompts().resolve(promptName + ".json");
        Files.writeString(promptFile, json, StandardCharsets.UTF_8);

        promptCache.remove("prompt:" + promptName);

        logger.info("Saved custom prompt: " + promptName);
    }

    /**
     * Delete a user override for a prompt, restoring the default. Resolves the
     * file from the SAME user prompt directory used by {@link #saveCustomPrompt}
     * and {@link #listAvailablePrompts}, so callers do not have to re-derive the
     * path (which risks diverging from the engine's actual location).
     *
     * @param promptName The name of the prompt whose override should be removed
     * @return true if an override existed and was deleted, false if none existed
     * @throws IOException if the override file exists but cannot be deleted
     */
    public boolean deleteCustomPrompt(String promptName) throws IOException {
        Path promptFile = userPrompts().resolve(promptName + ".json");
        if (!Files.exists(promptFile)) {
            return false;
        }
        Files.delete(promptFile);
        promptCache.remove("prompt:" + promptName);
        logger.info("Deleted custom prompt: " + promptName);
        return true;
    }

    /**
     * Whether a user override file exists for the given prompt name. Resolved
     * against the engine's own user prompt directory so callers stay consistent
     * with save/list/delete.
     *
     * @param promptName The name of the prompt to check
     * @return true if a user override exists for the prompt
     */
    public boolean hasUserOverride(String promptName) {
        return Files.exists(userPrompts().resolve(promptName + ".json"));
    }
}
