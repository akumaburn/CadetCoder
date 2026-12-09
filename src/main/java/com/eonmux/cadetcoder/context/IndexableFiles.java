package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.eonmux.cadetcoder.util.TextFiles;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Which files of a project the search index holds.
 *
 * <p>Thread-safe: it holds nothing but the walk's exclusions and the credential rules, which are.</p>
 */
final class IndexableFiles {

    /** What a walk of the project skips, as every other walk does. */
    private final ProjectTreeWalk treeWalk;

    /**
     * The shared credential denylist.
     *
     * <p>What is in the index is what {@code search} prints and what {@code edit} and {@code agent}
     * put into the prompt they send to the provider, so it answers to the same rule as
     * {@code read}. Skipping hidden files alone would catch {@code .env} by accident and nothing
     * else.</p>
     */
    private final SecurityValidator credentialRules;

    /**
     * @param treeWalk        what a walk of the project skips
     * @param credentialRules the run's credential denylist
     */
    IndexableFiles(ProjectTreeWalk treeWalk, SecurityValidator credentialRules) {
        this.treeWalk        = treeWalk;
        this.credentialRules = credentialRules;
    }

    /**
     * Every file under a directory that the index should hold.
     *
     * @param projectDir the project's root
     * @return the files, in the order the walk met them
     */
    List<File> under(File projectDir) {
        List<File> files = new ArrayList<>();
        collect(projectDir, files);
        return files;
    }

    private void collect(File dir, List<File> files) {
        File[] children = dir.listFiles();
        if (children == null) {
            // Not a directory, deleted mid-walk, or unreadable: skip it, keep traversing.
            return;
        }
        for (File file : children) {
            if (file.isHidden() || dir.isHidden()) {
                continue;
            }
            if (file.isDirectory()) {
                if (isWalkedInto(file)) {
                    collect(file, files);
                }
            } else if (isIndexable(file)) {
                files.add(file);
            }
        }
    }

    /** Whether a directory's contents belong to the project rather than to tooling beside it. */
    private boolean isWalkedInto(File directory) {
        // The tool's own .cadet directory is never indexed.
        return !".cadet".equals(directory.getName())
               && !treeWalk.isExcludedName(directory.getName());
    }

    /** Whether a file is small enough, not a credential, and not known to be binary. */
    private boolean isIndexable(File file) {
        return file.length() <= ContextEngine.MAX_CONTEXT_FILE_BYTES
               && !credentialRules.isSensitiveCredentialFile(file.getAbsolutePath())
               && !isKnownToBeBinary(file);
    }

    /**
     * Whether a file's content is something other than text.
     *
     * <p>The index stores whole file contents and {@code search}, {@code edit} and {@code agent}
     * read snippets back out of it, the last two straight into the prompt they send to the
     * provider. A {@code .class} file under the size cap, read as a string and stored, would offer
     * a constant pool to the model as project context.</p>
     *
     * <p>A file that cannot be read is NOT called binary: it is discovered, and
     * {@link ContextEngine#reindex} counts it among the files it could not read. Answering "binary"
     * here would drop it from the project without saying so.</p>
     *
     * @param file the candidate
     * @return whether its content is known not to be text
     */
    private static boolean isKnownToBeBinary(File file) {
        try {
            return !TextFiles.isTextFile(file.toPath());
        } catch (IOException unreadable) {
            return false;
        }
    }
}
