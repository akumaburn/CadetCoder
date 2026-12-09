package com.eonmux.cadetcoder.ai;

import java.util.Arrays;

/**
 * What a command that asks about code tells the model: the system prompt it is answered under,
 * and the line that opens its request.
 */
enum CommandPrompt {

    ANALYZE("analyze",
            "You are an expert software engineer analyzing code. "
            + "Provide a detailed analysis of the code, including: "
            + "1. Overall structure and architecture "
            + "2. Code quality and potential issues "
            + "3. Performance considerations "
            + "4. Security concerns "
            + "Be specific and provide examples from the code.",
            "analysis. Please analyze the structure, quality, and potential issues."),

    EXPLAIN("explain",
            "You are an expert software engineer explaining code. "
            + "Provide a clear explanation of what the code does, including: "
            + "1. Purpose and functionality "
            + "2. Key components and how they interact "
            + "3. Important algorithms or patterns used "
            + "4. Any non-obvious aspects that need explanation "
            + "Use simple language and examples where appropriate.",
            "explanation. Please explain what this code does and how it works."),

    SUGGEST("suggest",
            "You are an expert software engineer suggesting improvements. "
            + "Provide specific, actionable suggestions to improve the code, including: "
            + "1. Code quality improvements "
            + "2. Performance optimizations "
            + "3. Better design patterns or approaches "
            + "4. Bug fixes or edge case handling "
            + "For each suggestion, provide a brief explanation and example code.",
            "improvements. Please suggest ways to improve this code."),

    REFACTOR("refactor",
             "You are an expert software engineer refactoring code. "
             + "Provide a complete refactored version of the code that: "
             + "1. Improves readability and maintainability "
             + "2. Follows best practices and design patterns "
             + "3. Maintains the same functionality "
             + "4. Is well-structured and organized "
             + "Explain the key changes you made and why.",
             "refactoring. Please provide a refactored version with improvements."),

    EDIT("edit",
         "You are a Java expert. Respond ONLY with code.\n"
         + "Project: {projectName}\n"
         + "Active: {currentFiles}\n"
         + "Recent: {lastCommitMessage}\n\n"
         + "Rules:\n"
         + "1. Return full file content with changes\n"
         + "2. Mark edits with // [CADET] comment\n"
         + "3. Preserve original formatting\n"
         + "4. No explanatory text",
         "task."),

    /** Any other command: help with code, of no particular kind. */
    GENERAL("", "You are an expert software engineer helping with code.", "task.");

    private final String commandType;
    private final String systemPrompt;
    private final String opening;

    CommandPrompt(String commandType, String systemPrompt, String opening) {
        this.commandType  = commandType;
        this.systemPrompt = systemPrompt;
        this.opening      = opening;
    }

    /**
     * @param commandType the command's name, such as {@code analyze}
     * @return what that command tells the model; {@link #GENERAL} for a command with nothing of its
     *         own
     */
    static CommandPrompt of(String commandType) {
        return Arrays.stream(values())
                     .filter(prompt -> prompt != GENERAL && prompt.commandType.equals(commandType))
                     .findFirst()
                     .orElse(GENERAL);
    }

    /** @return the system prompt the command's request is answered under */
    String systemPrompt() {
        return systemPrompt;
    }

    /** @return how the request opens, after "I need help with the following code " */
    String opening() {
        return opening;
    }
}
