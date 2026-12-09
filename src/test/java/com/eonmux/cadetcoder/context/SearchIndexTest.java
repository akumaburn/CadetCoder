package com.eonmux.cadetcoder.context;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * The on-disk search index: opening it, writing files into it, and searching it.
 *
 * <p>Locks the bookkeeping a reindex relies on -- a checksum says whether a file is unchanged,
 * documents for files the project no longer offers are removed, writes become searchable only on
 * commit -- along with recovery from an unreadable index and the closed state.</p>
 */
class SearchIndexTest {

    @TempDir
    Path temp;

    private final StandardAnalyzer analyzer = new StandardAnalyzer();
    private       SearchIndex      index;
    private       Path             indexDir;

    @BeforeEach
    void openIndex() throws IOException {
        indexDir = temp.resolve("index");
        index    = new SearchIndex(indexDir.toString(), analyzer);
        index.openDiscardingIfUnreadable();
    }

    @AfterEach
    void closeIndex() throws IOException {
        index.close();
    }

    @Test
    void aFileAddedIsSearchableAtOnce() throws IOException {
        File file = Files.writeString(temp.resolve("Notes.md"), "the quarterly widget plan").toFile();

        index.add(file);

        assertThat(hitsFor("widget")).isEqualTo(1);
    }

    @Test
    void aFilePutIsSearchableOnlyOnceCommitted() throws IOException {
        File file = Files.writeString(temp.resolve("A.txt"), "gizmo").toFile();

        index.put(file, SearchIndex.checksumOf(file));
        long before = hitsFor("gizmo");
        index.commitAndRefresh();

        assertThat(before).isZero();
        assertThat(hitsFor("gizmo")).isEqualTo(1);
    }

    @Test
    void theIndexHoldsAFileOnlyWithTheChecksumItWasWrittenWith() throws IOException {
        File   file     = Files.writeString(temp.resolve("A.txt"), "first").toFile();
        String checksum = SearchIndex.checksumOf(file);
        index.put(file, checksum);
        index.commitAndRefresh();

        boolean same    = index.holds(file, checksum);
        boolean changed = index.holds(file, "0123");

        assertThat(same).isTrue();
        assertThat(changed).isFalse();
    }

    @Test
    void documentsForFilesNotDiscoveredAreForgotten() throws IOException {
        File kept = Files.writeString(temp.resolve("Kept.txt"), "alpha").toFile();
        File gone = Files.writeString(temp.resolve("Gone.txt"), "alpha").toFile();
        index.put(kept, SearchIndex.checksumOf(kept));
        index.put(gone, SearchIndex.checksumOf(gone));
        index.commitAndRefresh();

        int removed = index.forgetAllBut(Set.of(kept.getAbsolutePath()));
        index.commitAndRefresh();

        assertThat(removed).isEqualTo(1);
        assertThat(hitsFor("alpha")).isEqualTo(1);
    }

    @Test
    void theChecksumIsTheLowercaseMd5OfTheContents() throws IOException {
        File file = Files.writeString(temp.resolve("abc.txt"), "abc").toFile();

        String checksum = SearchIndex.checksumOf(file);

        assertThat(checksum).isEqualTo("900150983cd24fb0d6963f7d28e17f72");
    }

    @Test
    void anUnreadableIndexIsDiscardedAndOpenedAfresh() throws IOException {
        index.close();
        Path other = temp.resolve("broken");
        Files.createDirectories(other);
        Files.writeString(other.resolve("segments_1"), "not a Lucene segment file");
        index = new SearchIndex(other.toString(), analyzer);

        boolean discarded = index.openDiscardingIfUnreadable();

        assertThat(discarded).isTrue();
        assertThat(hitsFor("anything")).isZero();
    }

    @Test
    void aClosedIndexRefusesToBeWrittenOrSearched() throws IOException {
        index.close();

        assertThatThrownBy(index::requireWritable).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(index::requireSearchable).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(index::acquire).isInstanceOf(IllegalStateException.class);
    }

    private long hitsFor(String word) throws IOException {
        Query         query    = ContentQuery.forText(analyzer, word);
        IndexSearcher searcher = index.acquire();
        try {
            return searcher.search(query, 10).totalHits.value;
        } finally {
            SearchIndex.release(searcher);
        }
    }

    /** Whatever stops an index from opening is a reason to rebuild it, not to stop searching. */
    @Test
    void anIndexThatBreaksTheReaderOnOpeningIsRebuilt() throws IOException {
        index.close();
        SearchIndex reopened = new SearchIndex(indexDir.toString(), analyzer);
        try (MockedStatic<DirectoryReader> readers = mockStatic(DirectoryReader.class, CALLS_REAL_METHODS)) {
            readers.when(() -> DirectoryReader.open(any(IndexWriter.class)))
                   .thenThrow(new UnsupportedOperationException("an index this build cannot read"))
                   .thenCallRealMethod();

            assertThat(reopened.openDiscardingIfUnreadable()).isTrue();
        }
        index = reopened;
        File file = Files.writeString(temp.resolve("After.txt"), "rebuilt gadget").toFile();
        index.add(file);
        assertThat(hitsFor("gadget")).isEqualTo(1);
    }
}
