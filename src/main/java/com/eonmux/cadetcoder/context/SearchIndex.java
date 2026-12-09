package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.TextFiles;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.store.LockObtainFailedException;
import org.apache.lucene.util.ThreadInterruptedException;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;

/**
 * The Lucene index on disk: one document per file, keyed by its absolute path, and the reader and
 * searcher over it.
 *
 * <h2>Thread-safety</h2>
 *
 * <p>Guarded by the {@link ContextEngine} that owns it: every call that opens, writes, refreshes,
 * acquires or closes is made while holding the engine's monitor, which is what makes the reader and
 * the searcher one indivisible pair. The reader and searcher are volatile so a search that holds
 * a searcher of its own sees a complete swap rather than half of one. A search runs outside the
 * monitor on a searcher taken with {@link #acquire()}, so concurrent searches still overlap.</p>
 */
final class SearchIndex {

    private static final String CLOSED = "ContextEngine has been closed";

    private final String   indexPath;
    private final Analyzer analyzer;

    private FSDirectory     directory;
    private IndexWriter     writer;
    private volatile DirectoryReader reader;
    private volatile IndexSearcher   searcher;

    /**
     * @param indexPath where the index lives on disk
     * @param analyzer  how file contents are split into terms
     */
    SearchIndex(String indexPath, Analyzer analyzer) {
        this.indexPath = indexPath;
        this.analyzer  = analyzer;
    }

    /**
     * Opens the index, discarding and recreating it if what is on disk cannot be read.
     *
     * <p>An index is written by the Lucene of the day, and the version that wrote it may be older
     * than the version reading it -- a checkout carried across an upgrade, or an index left by an
     * earlier build. Lucene reports that as {@code Could not load codec 'Lucene95'}, which would
     * reach the user as an unactionable sentence about a JAR file and stay broken forever after:
     * {@code index}, {@code search}, {@code edit} and {@code agent} all open the index, so all four
     * would fail until someone thought to delete a directory nobody had mentioned.</p>
     *
     * <p>The index is a derived cache of files that are all still on disk, so there is nothing to
     * preserve and no reason to ask: throwing it away and rebuilding costs one scan and is what the
     * user would have had to do by hand. So whatever Lucene throws on reading what an older or
     * damaged index left is a reason to rebuild the cache, not to stop every command that
     * searches.</p>
     *
     * <p>Except an index another process holds, which is not an unreadable index, and where the
     * recovery would be a catastrophe: Lucene takes an exclusive write lock, so another CadetCoder
     * has the index open, and discarding it would delete the segments that process is still
     * writing into, along with the lock file itself. That index is not ours to throw away.</p>
     *
     * <p>Nor is an open that was stopped: an interrupt says nothing about what is on disk, so it
     * ends the open as stopped and leaves the index where it is; see {@link IndexStop}.</p>
     *
     * @return whether an unreadable index was discarded to open this one
     * @throws IOException if the index cannot be opened, or another process holds it
     * @throws InterruptedIOException if the open was stopped, with the thread's interrupt flag set
     */
    boolean openDiscardingIfUnreadable() throws IOException {
        try {
            openIndex();
            return false;
        } catch (LockObtainFailedException inUse) {
            closeQuietly();
            throw new IOException(
                    "The search index at " + indexPath + " is open in another CadetCoder process. "
                    + "Close it and try again, or point this run at an index of its own with "
                    + "'config indexing.indexLocation <path>'.", inUse);
        } catch (ThreadInterruptedException | ClosedByInterruptException stop) {
            closeQuietly();
            throw IndexStop.stopped("Opening the search index at " + indexPath, stop);
        } catch (IOException | RuntimeException first) {
            closeQuietly();
            if (!discardIndexFiles()) {
                throw first;
            }
            DebugLogger.getInstance().warn("SearchIndex",
                    "The index at " + indexPath + " could not be opened and was rebuilt", first);
            openIndex();
            return true;
        }
    }

    private void openIndex() throws IOException {
        this.directory = FSDirectory.open(Paths.get(indexPath));
        this.writer    = new IndexWriter(directory, new IndexWriterConfig(analyzer));
        this.reader    = DirectoryReader.open(writer);
        this.searcher  = new IndexSearcher(reader);
    }

    /** Releases whatever a failed open managed to acquire, so the files can be replaced. */
    private void closeQuietly() {
        try {
            close();
        } catch (IOException | IllegalStateException ignored) {
            // Already failing; a second failure while cleaning up adds nothing.
        }
    }

    /**
     * Deletes the index's own files, leaving the directory in place.
     *
     * @return whether the directory is now empty of index files
     */
    private boolean discardIndexFiles() {
        File dir = new File(indexPath);
        if (!dir.isDirectory()) {
            // Nothing on disk to blame: the open failed for some other reason, so let it surface.
            return false;
        }
        File[] existing = dir.listFiles();
        if (existing == null) {
            return false;
        }
        boolean cleared = true;
        for (File file : existing) {
            if (file.isFile() && !file.delete()) {
                cleared = false;
            }
        }
        return cleared;
    }

    /** Closes the reader, the writer and the directory, in that order. */
    void close() throws IOException {
        if (reader != null) {
            reader.close();
            reader = null;
        }
        if (writer != null) {
            writer.close();
            writer = null;
        }
        if (directory != null) {
            directory.close();
            directory = null;
        }
        searcher = null;
    }

    /** @throws IllegalStateException when the index can no longer be written */
    void requireWritable() {
        if (writer == null) {
            throw new IllegalStateException(CLOSED);
        }
    }

    /** @throws IllegalStateException when the index can no longer be searched */
    void requireSearchable() {
        if (searcher == null) {
            throw new IllegalStateException(CLOSED);
        }
    }

    /**
     * Adds one file to the index and makes it searchable.
     *
     * @param file the file to index
     * @throws IOException if the file cannot be read or the index cannot be written
     */
    void add(File file) throws IOException {
        requireWritable();
        Document doc = documentOf(file);
        writer.updateDocument(new Term("path", file.getAbsolutePath()), doc);
        writer.commit();
        refreshSearcher(); // Refresh searcher to make newly indexed content searchable
    }

    /**
     * Writes one file, with the checksum of the contents it was read with.
     *
     * <p>Neither committed nor searcher-refreshed here: this runs once per file inside a reindex,
     * and a Lucene commit is a durable fsync of the whole index -- committing per file would make
     * indexing a 438-file project 438 commits instead of one. {@link #commitAndRefresh()} commits
     * the batch when the reindex is done.</p>
     *
     * @param file     the file to index
     * @param checksum what {@link #checksumOf(File)} said of it, or empty to have it reconsidered
     * @throws IOException if the file cannot be read or the index cannot be written
     */
    void put(File file, String checksum) throws IOException {
        requireWritable();
        Document doc = documentOf(file);
        doc.add(new StringField("checksum", checksum, Field.Store.YES));
        writer.updateDocument(new Term("path", file.getAbsolutePath()), doc);
    }

    private static Document documentOf(File file) throws IOException {
        Document doc = new Document();
        doc.add(new StringField("path", file.getAbsolutePath(), Field.Store.YES));
        doc.add(new TextField(ContentQuery.FIELD, TextFiles.readText(file.toPath()), Field.Store.YES));
        doc.add(new StringField("filename", file.getName(), Field.Store.YES));
        return doc;
    }

    /**
     * Whether the index already holds a file with these contents.
     *
     * @param file     the file
     * @param checksum the checksum of its contents now
     * @return whether its document carries the same checksum
     * @throws IOException if the index cannot be read
     */
    boolean holds(File file, String checksum) throws IOException {
        TopDocs topDocs = searcher.search(new TermQuery(new Term("path", file.getAbsolutePath())), 1);
        if (topDocs.totalHits.value == 0) {
            return false;
        }
        return checksum.equals(searcher.doc(topDocs.scoreDocs[0].doc).get("checksum"));
    }

    /**
     * Removes from the index every document the project no longer offers.
     *
     * <p>The index outlives the run, so a reindex that only ever added and updated would let it
     * accumulate. A file deleted from the project would still be returned by {@code search} as
     * though it were current -- stale context handed to the model as fact -- and a credential file
     * indexed before the denylist covered it would go on being served. One rule covers both: the
     * index holds what discovery would index, and nothing else.</p>
     *
     * @param discovered absolute paths of the files this run would index
     * @return how many documents were removed
     * @throws IOException if the index cannot be read or written
     */
    int forgetAllBut(Set<String> discovered) throws IOException {
        int held = searcher.getIndexReader().numDocs();
        if (held == 0) {
            return 0;
        }
        TopDocs everything = searcher.search(new MatchAllDocsQuery(), held);
        int     removed    = 0;
        for (ScoreDoc scoreDoc : everything.scoreDocs) {
            String path = searcher.doc(scoreDoc.doc).get("path");
            if (path != null && !discovered.contains(path)) {
                writer.deleteDocuments(new Term("path", path));
                removed++;
            }
        }
        return removed;
    }

    /**
     * Makes everything written since the last commit durable and searchable.
     *
     * @throws IOException if the index cannot be written or reopened
     */
    void commitAndRefresh() throws IOException {
        writer.commit();
        refreshSearcher();
    }

    /**
     * Points the searcher at what the writer has written.
     *
     * <h2>Why the index is only thrown away once reopening has actually been tried</h2>
     *
     * <p>Emptying the index costs a full reindex of the project, so it is the last thing to try
     * rather than the first. A failure to CLOSE the old reader says nothing at all about whether a
     * new one can be opened, so the two are kept apart: letting go of the old reader cannot fail
     * the refresh, opening the new one is attempted on its own, and everything is discarded only
     * when that attempt has been made and has failed.</p>
     */
    private void refreshSearcher() throws IOException {
        requireWritable();
        letGoOfReader();
        try {
            openSearcher();
            return;
        } catch (IOException cannotOpen) {
            OutputFormatter.printWarning("Failed to refresh searcher: " +
                                         cannotOpen.getMessage() +
                                         ". Attempting to rebuild index from scratch.");
        }
        try {
            writer.deleteAll();
            writer.commit();
            letGoOfReader();
            openSearcher();
        } catch (IOException ex) {
            OutputFormatter.printError("Rebuilding index failed: " + ex.getMessage());
            throw ex;
        }
    }

    /** Opens a reader on what the writer has, and a searcher over it. */
    private void openSearcher() throws IOException {
        reader   = DirectoryReader.open(writer);
        searcher = new IndexSearcher(reader);
    }

    /**
     * Drops the reader the searcher was using.
     *
     * <p>A reader that will not close is a leaked file handle, not a broken index, and it is not a
     * reason to refuse to open a new one -- still less to empty the index. It is forgotten either
     * way, so nothing goes on reading through it.</p>
     *
     * <p>Closing a Lucene reader releases this index's reference to it rather than tearing it down
     * where it stands: a search that has taken a reference of its own through {@link #acquire()}
     * goes on reading the segments it started with, and the files are released when the last of
     * those searches has finished. That is what makes a refresh during a search safe.</p>
     */
    private void letGoOfReader() {
        if (reader == null) {
            return;
        }
        try {
            reader.close();
        } catch (IOException wontClose) {
            OutputFormatter.printWarning("The previous index reader would not close: "
                                         + wontClose.getMessage());
        }
        reader = null;
    }

    /**
     * A searcher to run one search on, with its reader held open until {@link #release} is called.
     *
     * @return the searcher to use
     * @throws IllegalStateException if the index has been closed
     */
    IndexSearcher acquire() {
        IndexSearcher current = searcher;
        if (current == null || !current.getIndexReader().tryIncRef()) {
            throw new IllegalStateException(CLOSED);
        }
        return current;
    }

    /**
     * Gives back a reader taken by {@link #acquire()}.
     *
     * <p>The last reference closes the files, which is how a reader retired mid-search is
     * eventually released. A failure to let go is a leaked file handle and nothing more, so it is
     * recorded rather than raised: the search it belongs to has already produced its answer.</p>
     *
     * @param held the searcher that was acquired
     */
    static void release(IndexSearcher held) {
        try {
            held.getIndexReader().decRef();
        } catch (IOException | IllegalStateException wontClose) {
            DebugLogger.getInstance().debug(
                    "ContextEngine", "An index reader would not close after a search: " + wontClose);
        }
    }

    /**
     * The MD5 of a file's contents, which is how a reindex tells an unchanged file from a changed one.
     *
     * @param file the file
     * @return the checksum, as lowercase hexadecimal
     * @throws IOException if the file cannot be read, or this JDK cannot compute MD5
     */
    static String checksumOf(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException neverOnAStandardJdk) {
            throw new IOException("MD5 algorithm not available", neverOnAStandardJdk);
        }
        return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file.toPath())));
    }
}
