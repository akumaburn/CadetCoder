package com.eonmux.cadetcoder.config;

/**
 * The {@code context} section of {@code config.json}.
 *
 * <p>Not thread-safe; see {@link Configuration}.</p>
 */
public final class ContextConfig {

    /** Fewest files a search can return and still be a search; Lucene refuses zero. */
    private static final int MIN_MAX_FILES = 1;

    private int      maxFiles            = 10;
    /**
     * How many lines of any one file are put in front of the model.
     *
     * <p>Applied where a file enters a prompt, so a long file is cut at a line the reader can see
     * ended, with a note saying how many more there were, rather than wherever the token budget
     * happened to run out. Zero or less means the whole file goes in.</p>
     */
    private int      maxLinesPerFile     = 500;
    /**
     * Project files put in front of the model whether or not a request mentions them.
     *
     * <p>An index search matches on what is inside a file, so a document a project has decided
     * always matters -- its coding conventions, its architecture notes -- is returned by no
     * search over the sentence the user typed. Named here, it goes in ahead of what the search
     * did return. Paths are relative to the project, and count against {@code maxFiles}.</p>
     */
    private String[] priorityFiles       = {};

    public int getMaxFiles() {
        return maxFiles;
    }

    /**
     * @param maxFiles how many files a search may put in front of the model; at least one,
     *                 because it is handed to Lucene as a result count and Lucene refuses
     *                 zero -- which failed every request that consults the index, for as long
     *                 as the setting said zero
     */
    public void setMaxFiles(int maxFiles) {
        this.maxFiles = SettingCorrections.atLeast(maxFiles, MIN_MAX_FILES);
    }

    public int getMaxLinesPerFile() {
        return maxLinesPerFile;
    }

    public void setMaxLinesPerFile(int maxLinesPerFile) {
        this.maxLinesPerFile = maxLinesPerFile;
    }

    public String[] getPriorityFiles() {
        return priorityFiles.clone();
    }

    public void setPriorityFiles(String[] priorityFiles) {
        this.priorityFiles = SettingCorrections.sanitizedList(priorityFiles);
    }
}
