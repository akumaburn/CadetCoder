package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.config.ContextConfig;
import com.eonmux.cadetcoder.config.IndexingConfig;
import com.eonmux.cadetcoder.config.LoggingConfig;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.eonmux.cadetcoder.util.Ticker;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.util.ThreadInterruptedException;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The project's search index, kept up to date with the files on disk, and the searches run on it.
 *
 * <h2>Thread-safety</h2>
 *
 * <p>One engine serves a run, and up to eight workers reach it at once through
 * {@code AgentPrompts.searchRelevantSnippets}, while any one of them can trigger a refresh --
 * {@link #ensureIndexed()} does, on the interval the configuration names. Every call that
 * writes, refreshes, acquires a searcher or closes holds this engine's monitor; a search itself
 * runs outside it on a searcher whose reader it holds open, so concurrent searches overlap and a
 * refresh cannot close the reader a search is part-way through. See {@link SearchIndex}.</p>
 */
public final class ContextEngine {

    /**
     * The largest file worth putting in front of a model.
     *
     * <p>Above this the content is almost always generated -- a bundled asset, a lock file, a data
     * dump -- and one such file can outweigh the whole project in the snippets a search returns.</p>
     *
     * <p>The same ceiling bounds what a name in a request pulls in ({@link NamedFiles}), because it
     * is the same question. A file too large to be worth searching is not one a request should be
     * able to paste into a prompt whole by naming it.</p>
     */
    public static final long MAX_CONTEXT_FILE_BYTES = 500L * 1024L;


    private final Settings       settings;
    private final Analyzer       analyzer;
    private final SearchIndex    index;
    private final IndexableFiles indexable;

    /**
     * Whether this process has brought the index up to date yet.
     *
     * <p>Kept apart from {@link #lastIndexedAt} because every reading of a ticker is an ordinary
     * one, so no value of it can stand for "never".</p>
     */
    private boolean indexedOnce;

    /**
     * When this process last brought the index up to date, as the ticker read then; read only once
     * {@link #indexedOnce} is set.
     *
     * <p>A moment and not only the flag: see {@link #ensureIndexed()} for why the flag alone would
     * be wrong.</p>
     */
    private long lastIndexedAt;

    /** Set when an unreadable index had to be discarded at open, for the caller to report. */
    private boolean indexRebuilt;

    /**
     * Opens the project's index, discarding one that cannot be read; see {@link #wasIndexRebuilt()}.
     *
     * @param settings what the engine indexes and searches by
     * @throws IOException if the index cannot be opened
     */
    public ContextEngine(Settings settings) throws IOException {
        this.settings     = Objects.requireNonNull(settings, "settings");
        LuceneNotices.quietenUnlessDebugging(settings.logging());
        this.indexable    = new IndexableFiles(new ProjectTreeWalk(settings.indexing()),
                                               settings.credentialRules());
        this.analyzer     = new StandardAnalyzer();
        this.index        = new SearchIndex(settings.indexing().getIndexLocation(), analyzer);
        this.indexRebuilt = index.openDiscardingIfUnreadable();
    }

    /**
     * What an engine indexes and searches by.
     *
     * <p>Immutable as a holder; the sections it holds are the run's own, read on every refresh and
     * search.</p>
     *
     * @param indexing        the indexing settings: where the index is, what it skips, how often
     *                        it is refreshed
     * @param context         the context settings, which bound how many files a search returns
     * @param logging         the logging settings, which say whether Lucene's notices are wanted
     * @param credentialRules the run's credential denylist, which the index answers to
     * @param ticker          what the refresh interval is measured on
     */
    public record Settings(IndexingConfig indexing, ContextConfig context,
                           LoggingConfig logging, SecurityValidator credentialRules, Ticker ticker) {
    }

    /**
     * Close all Lucene resources properly
     *
     * <p>Synchronized with the rest of the lifecycle so a caller shutting the engine down cannot
     * land between a refresh letting go of one reader and opening the next.</p>
     *
     * @throws IOException if the index cannot be closed
     */
    public synchronized void close() throws IOException {
        index.close();
    }

    /**
     * Whether the index on disk could not be read and was rebuilt from scratch when this engine
     * opened it.
     *
     * <p>Answered once. The engine lives as long as the run that opened it, so a flag that was
     * never put back would have every {@code index} after the one that discarded a stale index
     * repeat that it had been rebuilt, about a run that had read a perfectly good index.</p>
     *
     * @return {@code true} if an unreadable index was discarded
     */
    public boolean wasIndexRebuilt() {
        boolean thisTime = indexRebuilt;
        indexRebuilt = false;
        return thisTime;
    }

    /**
     * Adds one file to the index and makes it searchable.
     *
     * <p>Synchronized because it ends in a refresh, and a refresh replaces the reader every search
     * is reading through. Without the monitor a search could acquire the reader this method is in
     * the middle of retiring.</p>
     *
     * @param file the file to index
     * @throws IOException if the index cannot be written
     */
    public synchronized void indexFile(File file) throws IOException {
        index.add(file);
    }

    /**
     * Brings the index up to date with the project on disk.
     *
     * <p>Prints nothing. Announcing every file touched would, on a project of any size, bury
     * whatever the user had actually asked for under one line per file -- and {@code search},
     * {@code edit} and {@code agent} all reach this the first time they need context. What was
     * done is returned instead, for the caller to report in one line if it wants to.</p>
     *
     * @return how many files were indexed, left alone, and could not be read
     * @throws IOException if the index cannot be written
     * @throws InterruptedIOException if the reindex was stopped, with the thread's interrupt flag
     *                                set
     */
    public synchronized ReindexSummary reindex() throws IOException {
        index.requireWritable();
        index.requireSearchable();
        List<File>  filesToIndex = indexable.under(new File(System.getProperty("user.dir")));
        Set<String> discovered   = new HashSet<>();
        for (File file : filesToIndex) {
            discovered.add(file.getAbsolutePath());
        }
        int     removed = index.forgetAllBut(discovered);
        int[]   counts  = new int[Outcome.values().length];
        for (File file : filesToIndex) {
            counts[reindexOne(file).ordinal()]++;
        }
        index.commitAndRefresh();
        lastIndexedAt = settings.ticker().nanos();
        indexedOnce   = true;
        return new ReindexSummary(counts[Outcome.INDEXED.ordinal()],
                                  counts[Outcome.UNCHANGED.ordinal()],
                                  counts[Outcome.UNREADABLE.ordinal()], removed);
    }

    /** What a reindex did with one file. */
    private enum Outcome { INDEXED, UNCHANGED, UNREADABLE }

    /**
     * Indexes one file of a reindex, which costs only that file when it fails.
     *
     * @throws InterruptedIOException if the reindex was stopped, which ends it rather than the file
     */
    private Outcome reindexOne(File file) throws InterruptedIOException {
        try {
            String checksum = SearchIndex.checksumOf(file);
            if (index.holds(file, checksum)) {
                return Outcome.UNCHANGED;
            }
            index.put(file, checksum);
            return Outcome.INDEXED;
        } catch (ThreadInterruptedException | ClosedByInterruptException stop) {
            throw IndexStop.stopped("Indexing " + file.getAbsolutePath(), stop);
        } catch (IOException | RuntimeException unreadable) {
            // One file of the walk: whatever stops it is that file's, and the reindex goes on.
            DebugLogger.getInstance().debug("ContextEngine",
                    "Could not index " + file.getAbsolutePath(), unreadable);
            noteUnreadable(file);
            return Outcome.UNREADABLE;
        }
    }

    /**
     * Records a file that could not be read, without letting that failure end the reindex.
     *
     * <h2>Why the recovery needs a recovery</h2>
     *
     * <p>The file is indexed with an empty checksum so the next run reconsiders it -- but indexing
     * it means READING it, which is the thing that just failed. Left to throw, the handler for an
     * unreadable file would throw the same exception it was there to absorb, this time out of
     * {@link #reindex()} itself: one file at mode 000, one broken symlink, one file deleted between
     * discovery and indexing, and the walk would be abandoned where it stood, leaving
     * {@code search} to answer from a partial index without saying so.</p>
     *
     * <p>A file that cannot be read is simply left out. It carries no document, so the next reindex
     * finds nothing for its path and tries it again -- which is what the empty checksum was for.</p>
     *
     * @param file the file that could not be read
     * @throws InterruptedIOException if the reindex was stopped, which ends it rather than the file
     */
    private void noteUnreadable(File file) throws InterruptedIOException {
        try {
            index.put(file, "");
        } catch (ThreadInterruptedException | ClosedByInterruptException stop) {
            throw IndexStop.stopped("Indexing " + file.getAbsolutePath(), stop);
        } catch (IOException | RuntimeException cannotEither) {
            DebugLogger.getInstance().debug(
                    "ContextEngine",
                    "Skipping unreadable file " + file.getAbsolutePath() + ": "
                    + cannotEither.getMessage());
        }
    }

    /**
     * Indexes the project when it is due, for callers that need to search rather than to index.
     *
     * <p>Not done when the engine is built: {@code index} would then pay for it twice -- once on
     * the way to getting the engine, once when the command asked for the reindex it exists to
     * perform. Done here, there is one scan, on the first search that needs it, and none at all
     * when indexing is switched off.</p>
     *
     * <h2>Why once per process is not enough</h2>
     *
     * <p>"Once per process" is the whole of a one-shot command's life and no part of an interactive
     * session's. A shell left open all day would index the project when it started and never
     * again, so every file written after that -- by the user's editor, by this tool's own
     * {@code write} and {@code edit} -- would be invisible to {@code search} and absent from the
     * context the model was given. {@code indexing.refreshIntervalMinutes} says how often the
     * index is brought up to date instead.</p>
     *
     * @throws IOException if the index cannot be written
     */
    public synchronized void ensureIndexed() throws IOException {
        IndexingConfig indexing = settings.indexing();
        if (!indexing.isEnabled()
            || !dueForIndexing(indexing.getRefreshIntervalMinutes())) {
            return;
        }
        reindex();
    }

    /**
     * Whether the index should be brought up to date now.
     *
     * @param refreshIntervalMinutes how long an index stays fresh; {@code 0} means it is indexed
     *                               once and then left alone for the rest of the run
     * @return true if nothing has been indexed yet, or the interval has elapsed since it was
     */
    private boolean dueForIndexing(int refreshIntervalMinutes) {
        if (!indexedOnce) {
            return true;
        }
        if (refreshIntervalMinutes <= 0) {
            return false;
        }
        Duration fresh = Duration.ofMinutes(refreshIntervalMinutes);
        return settings.ticker().since(lastIndexedAt).compareTo(fresh) >= 0;
    }

    /** What a {@link #reindex()} did, for the caller that asked for it to report. */
    public static final class ReindexSummary {
        private final int indexed;
        private final int unchanged;
        private final int unreadable;
        private final int removed;

        /**
         * @param indexed    files whose contents were written to the index
         * @param unchanged  files already in the index with the same contents
         * @param unreadable files that could not be read
         */
        public ReindexSummary(int indexed, int unchanged, int unreadable) {
            this(indexed, unchanged, unreadable, 0);
        }

        /**
         * @param indexed    files whose contents were written to the index
         * @param unchanged  files already in the index with the same contents
         * @param unreadable files that could not be read
         * @param removed    documents dropped because the project no longer offers the file
         */
        public ReindexSummary(int indexed, int unchanged, int unreadable, int removed) {
            this.indexed    = indexed;
            this.unchanged  = unchanged;
            this.unreadable = unreadable;
            this.removed    = removed;
        }

        /** @return documents dropped because the project no longer offers the file */
        public int getRemoved() {
            return removed;
        }

        /** @return files whose contents were written to the index */
        public int getIndexed() {
            return indexed;
        }

        /** @return files already in the index with the same contents */
        public int getUnchanged() {
            return unchanged;
        }

        /** @return files that could not be read, indexed empty so the next run retries them */
        public int getUnreadable() {
            return unreadable;
        }

        /** @return every file considered */
        public int getTotal() {
            return indexed + unchanged + unreadable;
        }

        /** @return one line describing the run, for the command that asked for it */
        public String describe() {
            int    total = getTotal();
            String files = total + (total == 1 ? " file" : " files");
            StringBuilder text = new StringBuilder();
            if (indexed == 0 && unreadable == 0) {
                text.append(files).append(", all unchanged");
            } else if (unchanged == 0 && unreadable == 0) {
                text.append(files).append(" indexed");
            } else {
                text.append(files).append(": ").append(indexed).append(" indexed");
                if (unchanged > 0) {
                    text.append(", ").append(unchanged).append(" unchanged");
                }
            }
            if (unreadable > 0) {
                text.append(", ").append(unreadable).append(" unreadable");
            }
            if (removed > 0) {
                text.append(", ").append(removed).append(" removed");
            }
            return text.append('.').toString();
        }
    }

    /**
     * One snippet per file matching a request, for a prompt.
     *
     * @param naturalLanguage the request, as written
     * @return the snippets, most relevant first
     * @throws IOException           if the index cannot be read
     * @throws IllegalStateException if the engine has been closed
     */
    public List<String> searchRelevantSnippets(String naturalLanguage) throws IOException {
        return search(naturalLanguage);
    }

    /**
     * One snippet per file matching a query.
     *
     * <p>A search brings the index up to date first, so it answers to
     * {@code indexing.refreshIntervalMinutes} exactly as {@link #ensureIndexed()} does.</p>
     *
     * @param queryStr what to search for
     * @return the snippets, most relevant first
     * @throws IOException if the index cannot be read
     */
    public List<String> search(String queryStr) throws IOException {
        List<String> snippets = new ArrayList<>();
        for (ContextMatch match : find(queryStr)) {
            snippets.add(match.forPrompt());
        }
        return snippets;
    }

    /**
     * The files matching a query, each carrying the lines that matched.
     *
     * @param queryStr what to search for
     * @return the matches, most relevant first
     * @throws IOException           if the index cannot be read
     * @throws IllegalStateException if the engine has been closed
     */
    public List<ContextMatch> find(String queryStr) throws IOException {
        index.requireSearchable();
        ensureIndexed();
        Query query = ContentQuery.forText(analyzer, queryStr);
        if (query == null) {
            return new ArrayList<>();
        }
        // Taken once and held for the whole search. Read from the index a statement at a time, the
        // search could begin on one reader and finish on another -- or on one that a refresh
        // closed in between, which is the failure this guards.
        IndexSearcher held = acquireSearcher();
        try {
            TopDocs results = held.search(
                    query, settings.context().getMaxFiles());
            return matchesIn(held, results, ContentQuery.contentTerms(query));
        } finally {
            SearchIndex.release(held);
        }
    }

    private List<ContextMatch> matchesIn(IndexSearcher held, TopDocs results, Set<String> wanted)
            throws IOException {
        List<ContextMatch> matches = new ArrayList<>();
        for (ScoreDoc sd : results.scoreDocs) {
            Document                doc       = held.doc(sd.doc);
            RelevantLines.Selection selection = RelevantLines.from(doc.get(ContentQuery.FIELD),
                                                                   wanted, analyzer);
            matches.add(new ContextMatch(displayPath(doc.get("path"), doc.get("filename")),
                                         sd.score, selection.lines(), selection.elided()));
        }
        return matches;
    }

    /**
     * A searcher to run one search on, with its reader held open until the search is done.
     *
     * <h2>Why a search cannot just read the field</h2>
     *
     * <p>Eight workers share this engine, and a search is a sequence of calls -- one to score the
     * query, then one per hit to fetch the stored document. Between any two of them another thread
     * can finish an {@code indexFile} or reach the refresh interval, and the refresh closes the
     * reader underneath. Lucene reports that as {@link org.apache.lucene.store.AlreadyClosedException},
     * which becomes "Could not retrieve context" and a turn sent to the model with none of the
     * project in it -- a failure that looks like a project with nothing relevant in it rather than
     * like a bug.</p>
     *
     * <p>Taking a reference under the monitor settles both halves: the monitor makes the reader and
     * the searcher one indivisible pair, and the reference keeps that reader alive for as long as
     * the search needs it however many times the index is refreshed meanwhile.</p>
     *
     * @return the searcher to use; the caller must hand it back to {@link SearchIndex#release}
     * @throws IllegalStateException if the engine has been closed
     */
    private synchronized IndexSearcher acquireSearcher() {
        return index.acquire();
    }

    /**
     * A matched file's path as the reader should see it.
     *
     * <p>The index keys documents by absolute path, which is what makes them unique; what a person
     * types and what a model passes to {@code read} is the path relative to the project. A file
     * outside the project keeps its absolute path, because relativising it produces a chain of
     * {@code ../} that is worse than the path it came from.</p>
     *
     * @param absolutePath the path the index holds
     * @param fileName     the name to fall back to when there is no usable path
     * @return the path to show
     */
    private static String displayPath(String absolutePath, String fileName) {
        if (absolutePath == null || absolutePath.isBlank()) {
            return fileName == null ? "(unknown)" : fileName;
        }
        try {
            Path project = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
            Path file    = Paths.get(absolutePath).toAbsolutePath().normalize();
            if (file.startsWith(project)) {
                return project.relativize(file).toString();
            }
        } catch (InvalidPathException unparseable) {
            // An unparseable path is still worth reporting as the index holds it.
            return absolutePath;
        }
        return absolutePath;
    }
}
