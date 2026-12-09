package com.eonmux.cadetcoder.config;

import com.eonmux.cadetcoder.util.UserPath;

/**
 * The settings tree, as deserialized from the user-editable {@code config.json}; each section is a
 * class of its own in this package.
 *
 * <h2>Sections are never null</h2>
 *
 * <p>Jackson populates this object by calling the setters with whatever the file contains, so a JSON
 * {@code null} arrives here as a Java {@code null}. Every consumer reads a section directly --
 * {@code getSecurity().isReadOnlyMode()}, {@code getGit().isEnabled()} -- and there are far more
 * readers than writers, so the guard belongs here rather than at each use. Each section setter
 * therefore substitutes a freshly defaulted section for {@code null}, which makes "the section is
 * absent" and "the section is null" mean the same thing, and lets every getter be dereferenced
 * without a check.</p>
 *
 * <p>{@code baseDir} is the same rule for the same reason, and the most important instance of it:
 * {@code ConfigStore} reads it while opening, to make the directories, before anything can report
 * a problem, so a null there would fail every invocation -- including the
 * {@code cadet config baseDir <value>} that would repair the file. {@code logging.logFile} and
 * {@code indexing.indexLocation} are read the same way, at start-up, outside the
 * {@code IOException} {@code ConfigStore} catches, so they are held to it too.</p>
 *
 * <h2>Why a value out of range is corrected here</h2>
 *
 * <p>{@link ConfigOverrides} checks the range of every numeric setting at the moment a person types
 * the value. That is the right place for the typed path and it is only one of the two:
 * {@code ConfigFile} deserializes straight into the section setters, so a number written into
 * {@code config.json} -- the file this project documents as hand-edited -- reaches the field with
 * nothing else looking at it. {@code {"context": {"maxFiles": 0}}} would make every request that
 * consults the index fail, because Lucene refuses a result count of zero.</p>
 *
 * <p>So the rule lives where the value is set, and both paths get the same answer; see
 * {@link SettingCorrections}. A person typing the value is still told, because
 * {@code ConfigOverrides} refuses before it ever reaches a setter; a file gets the nearest value the
 * setting can mean anything at. Where a field's own documentation gives a value outside that range
 * a meaning of its own -- zero lines per file meaning the whole file, a zero size limit meaning the
 * shipped default -- that meaning is kept, because it is the setting's answer rather than the
 * absence of one.</p>
 *
 * <h2>Threads</h2>
 *
 * <p>Not thread-safe, nor are its sections. One configuration is read by every thread of the
 * process, so a caller that changes a setting while workers run must synchronise externally.</p>
 */
public final class Configuration {
    /** Where global files live when {@code baseDir} names nowhere; not a setting of its own. */
    private final String            defaultBaseDir;
    private       AiConfig          ai             = new AiConfig();
    private       ContextConfig     context        = new ContextConfig();
    private       IndexingConfig    indexing       = new IndexingConfig();
    private       GitConfig         git            = new GitConfig();
    private       UiConfig          ui             = new UiConfig();
    private       PerformanceConfig performance    = new PerformanceConfig();
    private       SecurityConfig    security       = new SecurityConfig();
    private       LoggingConfig     logging        = new LoggingConfig();
    private       CompactionConfig  compaction     = new CompactionConfig();
    private       String            baseDir;

    /** The shipped settings, keeping global files in the user's {@link CadetHome}. */
    public Configuration() {
        this(CadetHome.ofUser());
    }

    /**
     * The shipped settings.
     *
     * @param home where global files live unless {@code baseDir} says otherwise
     */
    public Configuration(CadetHome home) {
        this.defaultBaseDir = home.toString();
        this.baseDir        = defaultBaseDir;
    }

    public AiConfig getAi() {
        return ai;
    }

    public void setAi(AiConfig ai) {
        this.ai = ai != null ? ai : new AiConfig();
    }

    public ContextConfig getContext() {
        return context;
    }

    public void setContext(ContextConfig context) {
        this.context = context != null ? context : new ContextConfig();
    }

    public IndexingConfig getIndexing() {
        return indexing;
    }

    public void setIndexing(IndexingConfig indexing) {
        this.indexing = indexing != null ? indexing : new IndexingConfig();
    }

    public GitConfig getGit() {
        return git;
    }

    public void setGit(GitConfig git) {
        this.git = git != null ? git : new GitConfig();
    }

    public UiConfig getUi() {
        return ui;
    }

    public void setUi(UiConfig ui) {
        this.ui = ui != null ? ui : new UiConfig();
    }

    public PerformanceConfig getPerformance() {
        return performance;
    }

    public void setPerformance(PerformanceConfig performance) {
        this.performance = performance != null ? performance : new PerformanceConfig();
    }

    public SecurityConfig getSecurity() {
        return security;
    }

    public void setSecurity(SecurityConfig security) {
        this.security = security != null ? security : new SecurityConfig();
    }

    public LoggingConfig getLogging() {
        return logging;
    }

    public void setLogging(LoggingConfig logging) {
        this.logging = logging != null ? logging : new LoggingConfig();
    }

    public String getBaseDir() {
        return baseDir;
    }

    /**
     * @param baseDir where global files live; a leading {@code ~} means the home directory, and
     *                blank means the default location
     */
    public void setBaseDir(String baseDir) {
        this.baseDir = baseDir == null || baseDir.isBlank()
                       ? defaultBaseDir : UserPath.expanded(baseDir);
    }

    /**
     * Where global files live when {@code baseDir} names nowhere.
     *
     * <p>Not a bean property, so it is never written to the file: it is where the program runs,
     * not something the user configured.</p>
     *
     * @return the default base directory
     */
    String defaultBaseDir() {
        return defaultBaseDir;
    }

    public CompactionConfig getCompaction() {
        return compaction;
    }

    public void setCompaction(CompactionConfig compaction) {
        this.compaction = compaction != null ? compaction : new CompactionConfig();
    }
}
