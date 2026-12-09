package com.eonmux.cadetcoder.config;

/**
 * The {@code git} section of {@code config.json}.
 *
 * <p>Not thread-safe; see {@link Configuration}.</p>
 */
public final class GitConfig {

    /**
     * Fewest commits that may be asked for.
     *
     * <p>Zero, because zero says something: {@code RepositoryContext} carries no history at
     * all for it, which is how a user turns the commit list off without turning off the branch
     * and status lines beside it. Only a negative count means nothing, and that is what this
     * floor refuses.</p>
     */
    private static final int MIN_COMMIT_HISTORY = 0;

    /** Shortest wait between one automatic commit and the next. */
    private static final int MIN_AUTO_COMMIT_INTERVAL_MINUTES = 1;

    private boolean enabled              = true;
    private boolean includeBranches      = false;
    private boolean includeCommitHistory = false;
    private int     maxCommitHistory     = 10;

    private boolean autoCommitEnabled     = false;
    private String  commitMessageTemplate = "Auto-commit on {date}";
    private String  commitTrigger         = "onChange"; // Possible values: onChange, onInterval

    /** How often the "onInterval" trigger commits, in minutes. */
    private int     autoCommitIntervalMinutes = 60;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isIncludeBranches() {
        return includeBranches;
    }

    public void setIncludeBranches(boolean includeBranches) {
        this.includeBranches = includeBranches;
    }

    public boolean isIncludeCommitHistory() {
        return includeCommitHistory;
    }

    public void setIncludeCommitHistory(boolean includeCommitHistory) {
        this.includeCommitHistory = includeCommitHistory;
    }

    public int getMaxCommitHistory() {
        return maxCommitHistory;
    }

    /** @param maxCommitHistory how many commits go into the context; {@code 0} for none */
    public void setMaxCommitHistory(int maxCommitHistory) {
        this.maxCommitHistory = SettingCorrections.atLeast(maxCommitHistory, MIN_COMMIT_HISTORY);
    }

    public boolean isAutoCommitEnabled() {
        return autoCommitEnabled;
    }

    public void setAutoCommitEnabled(boolean autoCommitEnabled) {
        this.autoCommitEnabled = autoCommitEnabled;
    }

    public String getCommitMessageTemplate() {
        return commitMessageTemplate;
    }

    public void setCommitMessageTemplate(String commitMessageTemplate) {
        this.commitMessageTemplate = commitMessageTemplate;
    }

    public String getCommitTrigger() {
        return commitTrigger;
    }

    public void setCommitTrigger(String commitTrigger) {
        this.commitTrigger = commitTrigger;
    }

    public int getAutoCommitIntervalMinutes() {
        return autoCommitIntervalMinutes;
    }

    /**
     * @param autoCommitIntervalMinutes how often the interval trigger commits; at least one
     *                                  minute, since an interval of zero is a commit attempt
     *                                  with no wait between one and the next
     */
    public void setAutoCommitIntervalMinutes(int autoCommitIntervalMinutes) {
        this.autoCommitIntervalMinutes = SettingCorrections.atLeast(autoCommitIntervalMinutes, MIN_AUTO_COMMIT_INTERVAL_MINUTES);
    }
}
