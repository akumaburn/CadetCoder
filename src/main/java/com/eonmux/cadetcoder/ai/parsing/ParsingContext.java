package com.eonmux.cadetcoder.ai.parsing;


import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Context information provided to parsing strategies to help them make better decisions.
 * This includes user request context, session history, and parsing preferences.
 */
public final class ParsingContext {
    
    private final String userRequest;
    private final String workingDirectory;
    private final Map<String, Object> sessionState;
    private final List<String> recentCommands;
    private final Set<String> availableCommands;
    private final Map<String, String> environmentVariables;
    private final boolean strictMode;
    private final int maxRetries;
    private final double confidenceThreshold;
    
    private static final int     DEFAULT_MAX_RETRIES          = 3;
    private static final double  DEFAULT_CONFIDENCE_THRESHOLD = 0.7;

    /** What a request asks for, by the words that signal it, in order of precedence. */
    private static final CueTable INTENTS = CueTable.of(List.of(
        Map.entry("read", List.of("read", "show", "display", "view")),
        Map.entry("write", List.of("write", "create", "save")),
        Map.entry("edit", List.of("edit", "modify", "change", "update")),
        Map.entry("search", List.of("search", "find", "grep")),
        Map.entry("list", List.of("list", "ls", "dir")),
        Map.entry("execute", List.of("run", "execute", "bash")),
        Map.entry("analyze", List.of("analyze", "explain"))));

    /** The command each intent is best served by. */
    private static final Map<String, String> COMMAND_FOR_INTENT = Map.of(
        "read", "read",
        "write", "write",
        "edit", "edit",
        "search", "grep",
        "list", "ls",
        "execute", "bash",
        "analyze", "analyze");

    /** Words that join one step of a request to the next. */
    private static final List<String> SEQUENCE_WORDS =
        List.of(" and ", " then ", " after ", " first ", " next ", " finally ");

    /**
     * A context with the default preferences and nothing yet known about the session.
     *
     * @param userRequest      what the user asked
     * @param workingDirectory the directory the session works in
     */
    public ParsingContext(String userRequest, String workingDirectory) {
        this(new Builder(userRequest).workingDirectory(workingDirectory));
    }

    private ParsingContext(Builder builder) {
        this.userRequest = builder.userRequest;
        this.workingDirectory = builder.workingDirectory;
        this.sessionState = new HashMap<>(builder.sessionState);
        this.recentCommands = new ArrayList<>(builder.recentCommands);
        this.availableCommands = new HashSet<>();
        this.availableCommands.addAll(builder.availableCommands);
        this.environmentVariables = new HashMap<>(builder.environmentVariables);
        this.strictMode = builder.strictMode;
        this.maxRetries = builder.maxRetries;
        this.confidenceThreshold = builder.confidenceThreshold;
    }

    /**
     * Collects a context's request, session and preferences step by step. Not thread-safe; each
     * parse builds its own.
     */
    public static final class Builder {
        private final String userRequest;
        private String workingDirectory;
        private final Map<String, Object> sessionState = new HashMap<>();
        private List<String> recentCommands = new ArrayList<>();
        private Set<String> availableCommands = new HashSet<>();
        private final Map<String, String> environmentVariables = new HashMap<>();
        private boolean strictMode;
        private int maxRetries = DEFAULT_MAX_RETRIES;
        private double confidenceThreshold = DEFAULT_CONFIDENCE_THRESHOLD;

        /**
         * @param userRequest what the user asked; the working directory starts as the process's
         */
        public Builder(String userRequest) {
            this.userRequest = userRequest;
            this.workingDirectory = System.getProperty("user.dir");
        }

        public Builder workingDirectory(String workingDirectory) {
            this.workingDirectory = workingDirectory;
            return this;
        }
        
        public Builder addSessionState(String key, Object value) {
            this.sessionState.put(key, value);
            return this;
        }
        
        public Builder addRecentCommand(String command) {
            this.recentCommands.add(command);
            return this;
        }
        
        public Builder setRecentCommands(List<String> commands) {
            this.recentCommands = new ArrayList<>(commands);
            return this;
        }
        
        public Builder addAvailableCommand(String command) {
            this.availableCommands.add(command);
            return this;
        }
        
        public Builder setAvailableCommands(Set<String> commands) {
            this.availableCommands = new HashSet<>(commands);
            return this;
        }
        
        public Builder addEnvironmentVariable(String key, String value) {
            this.environmentVariables.put(key, value);
            return this;
        }
        
        /**
         * Asks the strategies to read the reply strictly. Contexts are lenient unless asked.
         *
         * @return this builder
         */
        public Builder strictMode() {
            this.strictMode = true;
            return this;
        }
        
        public Builder maxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }
        
        public Builder confidenceThreshold(double threshold) {
            this.confidenceThreshold = threshold;
            return this;
        }
        
        /** @return the context, holding copies of everything given so far */
        public ParsingContext build() {
            return new ParsingContext(this);
        }
    }
    
    // Getters
    public String getUserRequest() {
        return userRequest;
    }
    
    public String getWorkingDirectory() {
        return workingDirectory;
    }
    
    public Map<String, Object> getSessionState() {
        return new HashMap<>(sessionState);
    }
    
    public Object getSessionValue(String key) {
        return sessionState.get(key);
    }
    
    public String getSessionString(String key) {
        Object value = sessionState.get(key);
        return value != null ? value.toString() : null;
    }
    
    public List<String> getRecentCommands() {
        return new ArrayList<>(recentCommands);
    }
    
    public Set<String> getAvailableCommands() {
        return new HashSet<>(availableCommands);
    }
    
    public Map<String, String> getEnvironmentVariables() {
        return new HashMap<>(environmentVariables);
    }
    
    public String getEnvironmentVariable(String key) {
        return environmentVariables.get(key);
    }
    
    public boolean isStrictMode() {
        return strictMode;
    }
    
    public int getMaxRetries() {
        return maxRetries;
    }
    
    public double getConfidenceThreshold() {
        return confidenceThreshold;
    }
    
    // Utility methods
    public boolean hasSessionValue(String key) {
        return sessionState.containsKey(key);
    }
    
    /**
     * Whether a verb a model wrote names a command that can run.
     *
     * <p>Asked of the verb the dispatcher will use, not the verb as typed. Every parser screens an
     * action with this before marking it INVALID_COMMAND, and the dispatcher resolves synonyms and
     * strips a leading slash through
     * {@link com.eonmux.cadetcoder.ai.parsing.CommandAliases#canonicalize(String)}. Comparing the raw
     * spelling against the registry's keys asked a different question from the one that decides
     * what runs: {@code show}, {@code create}, {@code list}, {@code execute} and {@code /read} were
     * all refused here and would all have dispatched correctly, so a well-formed action was dropped
     * and the turn spent on a "could not be parsed" correction.</p>
     *
     * @param command the verb as the model wrote it
     * @return whether it resolves to a registered command
     */
    public boolean isCommandAvailable(String command) {
        return availableCommands.contains(CommandAliases.canonicalize(command));
    }
    
    public boolean wasCommandRecentlyUsed(String command) {
        return recentCommands.contains(command);
    }
    
    public String getMostRecentCommand() {
        return recentCommands.isEmpty() ? null : recentCommands.get(recentCommands.size() - 1);
    }
    
    public List<String> getRecentCommands(int count) {
        if (recentCommands.size() <= count) {
            return new ArrayList<>(recentCommands);
        }
        return new ArrayList<>(recentCommands.subList(recentCommands.size() - count, recentCommands.size()));
    }
    
    /**
     * Infers the likely intent from the user request.
     *
     * @return read, write, edit, search, list, execute or analyze; {@code unknown} when the request
     *         signals none of them or there is no request
     */
    public String inferIntent() {
        if (userRequest == null) {
            return "unknown";
        }
        return INTENTS.firstCuedIn(userRequest.toLowerCase()).orElse("unknown");
    }

    /**
     * Suggests the most likely command based on the user request and context.
     *
     * @return the command the request's intent is best served by, or else the most recent command;
     *         {@code null} when there is neither
     */
    public String suggestCommand() {
        return commandForIntent(inferIntent()).orElseGet(this::getMostRecentCommand);
    }

    /**
     * The command an intent is best served by.
     *
     * @param intent an intent as {@link #inferIntent} names it
     * @return the command, empty for {@code unknown}
     */
    static Optional<String> commandForIntent(String intent) {
        return Optional.ofNullable(COMMAND_FOR_INTENT.get(intent));
    }

    /**
     * Determines if the user request suggests multiple actions.
     *
     * @return whether the request joins one step to another
     */
    public boolean isMultiStepRequest() {
        if (userRequest == null) {
            return false;
        }
        String lower = userRequest.toLowerCase();
        return SEQUENCE_WORDS.stream().anyMatch(lower::contains);
    }

    /**
     * Extracts potential file paths from the user request.
     *
     * @return file-looking words in the request, in order
     */
    public List<String> extractPotentialFilePaths() {
        return extractPotentialFilePaths(userRequest);
    }

    /**
     * Extracts potential file paths from any text.
     *
     * <p>Static because a parser needs this for the text the MODEL produced, not only for the
     * request. Bound to the request alone, a parser that wanted the path out of an action had no
     * way to ask, and quietly used the request's path instead -- so an action naming one file could
     * be dispatched against a different one the user had merely mentioned.</p>
     *
     * @param text any text; {@code null} yields an empty list
     * @return file-looking words in the text, in order
     */
    public static List<String> extractPotentialFilePaths(String text) {
        List<String> paths = new ArrayList<>();
        if (text == null) return paths;
        
        // Simple regex to find file-like patterns
        String[] words = text.split("\\s+");
        for (String word : words) {
            // Look for file extensions or path separators
            if (word.contains(".") && (word.contains("/") || word.contains("\\") || word.matches(".*\\.[a-zA-Z0-9]{1,4}$"))) {
                paths.add(word);
            }
        }
        
        return paths;
    }
    
    /**
     * Creates a context summary for debugging and logging
     */
    public String getContextSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("ParsingContext Summary:\n");
        sb.append("  User Request: ").append(userRequest).append("\n");
        sb.append("  Working Directory: ").append(workingDirectory).append("\n");
        sb.append("  Inferred Intent: ").append(inferIntent()).append("\n");
        sb.append("  Suggested Command: ").append(suggestCommand()).append("\n");
        sb.append("  Recent Commands: ").append(recentCommands).append("\n");
        sb.append("  Available Commands: ").append(availableCommands.size()).append(" commands\n");
        sb.append("  Multi-step Request: ").append(isMultiStepRequest()).append("\n");
        sb.append("  Strict Mode: ").append(strictMode).append("\n");
        sb.append("  Confidence Threshold: ").append(confidenceThreshold).append("\n");
        
        List<String> potentialPaths = extractPotentialFilePaths();
        if (!potentialPaths.isEmpty()) {
            sb.append("  Potential File Paths: ").append(potentialPaths).append("\n");
        }
        
        return sb.toString();
    }
    
    @Override
    public String toString() {
        return String.format("ParsingContext{userRequest='%s', workingDirectory='%s', recentCommands=%d, availableCommands=%d}", 
                           userRequest, workingDirectory, recentCommands.size(), availableCommands.size());
    }
}