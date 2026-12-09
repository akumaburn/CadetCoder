package com.eonmux.cadetcoder.config;

/**
 * The {@code security} section of {@code config.json}.
 *
 * <p>Not thread-safe; see {@link Configuration}.</p>
 */
public final class SecurityConfig {

    /** Shipped ceiling on write content, in megabytes. */
    public static final int DEFAULT_MAX_FILE_CONTENT_MB = 10;

    private boolean  allowRemoteExecution = false;
    /**
     * Shell programs a run in sandbox mode may start; empty means the shipped list.
     *
     * <p>This is about {@code bash}: the first word of a command line, matched against the
     * programs sandbox mode is willing to let run. It is never matched against the tool's own
     * action names, so a user who narrows it to restrict the shell does not also stop the agent
     * reading and writing files; {@link #allowedActions} is that list.</p>
     */
    private String[] allowedCommands      = {};
    /**
     * Actions a model may ask for; empty means all of them.
     *
     * <p>The tool's own vocabulary -- {@code read}, {@code write}, {@code bash} and the rest --
     * rather than shell programs. Separate from {@link #allowedCommands} because they are
     * different namespaces and one list cannot be both without one of the two readers being
     * wrong about what the user meant.</p>
     */
    private String[] allowedActions       = {};
    private boolean  sandboxMode          = false;
    private boolean  readOnlyMode         = false;
    private boolean  requireConfirmation  = true;
    /**
     * Whether file commands may reach paths outside the working directory.
     *
     * <p>Off by default, so a model working in one project cannot read or change files in
     * another one, or in the user's home directory, unless the user turns this on.</p>
     */
    private boolean  allowOutsideProject  = false;
    /**
     * The permission mode a session starts in: who answers when a command or an edit needs
     * approval.
     *
     * <p>{@code auto}, the default, puts the question to the model in a request of its own.
     * That suits a long agentic run whose commands are routine, and a worker's question
     * reaches no person. {@code ask} puts it to the person at the terminal, so no command
     * runs on the model's word alone; {@code manual} is its older name. {@code allow} asks
     * nobody. No mode can approve what the static screens refuse outright -- see
     * {@code SecurityValidator.CommandScreening}. The session can change mode with
     * {@code Shift+Tab}; see {@code PermissionModes}.</p>
     */
    private String   commandApproval      = "auto";
    /** Largest file content a write may carry, in megabytes. */
    private int      maxFileContentSize   = DEFAULT_MAX_FILE_CONTENT_MB;
    /** Whether these are defaults standing in for a file that could not be read. */
    private Origin   origin               = Origin.AS_WRITTEN;

    /** Where these settings came from, as far as what they leave unsaid is concerned. */
    private enum Origin {
        /** From the file, or the shipped defaults when there is no file: absent means default. */
        AS_WRITTEN,
        /** Defaults standing in for a file that could not be read: absent means unknown. */
        UNREADABLE_FILE
    }

    /**
     * Marks these settings as defaults standing in for a configuration file that could not be read,
     * so a list the user may have narrowed is not read as the shipped "no narrowing".
     */
    void markFileUnreadable() {
        origin = Origin.UNREADABLE_FILE;
    }

    /**
     * Whether these are defaults standing in for a configuration file that could not be read.
     *
     * <p>Not a setting, so it is never written to the file.</p>
     *
     * @return whether what the file said is unknown
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isFileUnreadable() {
        return origin == Origin.UNREADABLE_FILE;
    }

    public boolean isAllowRemoteExecution() {
        return allowRemoteExecution;
    }

    public void setAllowRemoteExecution(boolean allowRemoteExecution) {
        this.allowRemoteExecution = allowRemoteExecution;
    }

    public String[] getAllowedCommands() {
        return allowedCommands.clone();
    }

    public void setAllowedCommands(String[] allowedCommands) {
        this.allowedCommands = SettingCorrections.sanitizedList(allowedCommands);
    }

    public String[] getAllowedActions() {
        return allowedActions.clone();
    }

    public void setAllowedActions(String[] allowedActions) {
        this.allowedActions = SettingCorrections.sanitizedList(allowedActions);
    }

    public boolean isSandboxMode() {
        return sandboxMode;
    }

    public void setSandboxMode(boolean sandboxMode) {
        this.sandboxMode = sandboxMode;
    }

    public boolean isReadOnlyMode() {
        return readOnlyMode;
    }

    public void setReadOnlyMode(boolean readOnlyMode) {
        this.readOnlyMode = readOnlyMode;
    }

    public boolean isRequireConfirmation() {
        return requireConfirmation;
    }

    public void setRequireConfirmation(boolean requireConfirmation) {
        this.requireConfirmation = requireConfirmation;
    }

    public boolean isAllowOutsideProject() {
        return allowOutsideProject;
    }

    public void setAllowOutsideProject(boolean allowOutsideProject) {
        this.allowOutsideProject = allowOutsideProject;
    }

    /**
     * @return the permission mode a session starts in: {@code auto}, {@code ask} or
     *         {@code allow}; {@code manual} is the older name for {@code ask}
     */
    public String getCommandApproval() {
        return commandApproval;
    }

    public void setCommandApproval(String commandApproval) {
        // Blank is the setting cleared rather than a third mode, so it means the default.
        this.commandApproval = commandApproval == null || commandApproval.isBlank()
                               ? "auto" : commandApproval.trim().toLowerCase();
    }

    public int getMaxFileContentSize() {
        return maxFileContentSize;
    }

    public void setMaxFileContentSize(int maxFileContentSize) {
        this.maxFileContentSize = maxFileContentSize;
    }

    /**
     * The same limit in bytes, which is the unit every caller actually compares against.
     *
     * <p>Computed once, here, so callers cannot disagree. {@code maxSizeMB * 1024 * 1024} in
     * {@code int} arithmetic overflows at 2048: the limit becomes negative and every write is
     * refused with a message naming a 2048MB limit the user has just raised. A configured value of
     * zero or less is meaningless as a limit and would have the same effect, so it falls back to
     * the shipped default rather than to "refuse everything" or, worse, to "no limit at all".</p>
     *
     * @return the maximum content size in bytes, always positive
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public long getMaxFileContentBytes() {
        int megabytes = maxFileContentSize > 0 ? maxFileContentSize : DEFAULT_MAX_FILE_CONTENT_MB;
        return (long) megabytes * 1024L * 1024L;
    }
}
