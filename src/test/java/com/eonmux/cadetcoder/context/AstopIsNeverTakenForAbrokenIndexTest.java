package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;

import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.ThreadInterruptedException;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * A request to stop that reaches the index as a failure is a stop, not a broken index or an
 * unreadable file.
 *
 * <p>Lucene answers an interrupted wait with its unchecked {@link ThreadInterruptedException}, and
 * a file channel closed by an interrupt throws {@link ClosedByInterruptException}. Answered as an
 * unreadable index, the stop would discard the index on disk; answered as an unreadable file, it
 * would be swallowed and the reindex would go on. Either way the person who asked to stop would
 * not be heard.</p>
 */
public class AstopIsNeverTakenForAbrokenIndexTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TestOutputCapture output;
    private String            wasWorkingDir;
    private File              project;
    private File              indexDirectory;
    private Configuration     config;

    private final OpenedEngines engines = new OpenedEngines();

    @Before
    public void setUp() throws Exception {
        output         = new TestOutputCapture();
        wasWorkingDir  = System.getProperty("user.dir");
        project        = folder.newFolder("test-project");
        indexDirectory = folder.newFolder("index");
        System.setProperty("user.dir", project.getAbsolutePath());
        config = TestServices.create(folder.newFolder().toPath()).settings();
        config.getIndexing().setEnabled(false);
        config.getIndexing().setIndexLocation(indexDirectory.getAbsolutePath());
        config.getContext().setMaxFiles(50);
    }

    @After
    public void tearDown() {
        Thread.interrupted();
        output.restore();
        if (wasWorkingDir != null) {
            System.setProperty("user.dir", wasWorkingDir);
        }
        engines.close();
    }

    @Test
    public void anOpenThatIsStoppedLeavesTheIndexOnDisk() throws Exception {
        try (OpenedEngines first = new OpenedEngines()) {
            ContextEngine engine = first.open(config);
            Path          file   = Files.writeString(project.toPath().resolve("kept.txt"), "kept");
            engine.indexFile(file.toFile());
        }
        Set<String> before = Set.of(indexDirectory.list());
        assertThat(before).as("an index is on disk to be kept").isNotEmpty();

        try (MockedStatic<FSDirectory> directories = mockStatic(FSDirectory.class, CALLS_REAL_METHODS)) {
            directories.when(() -> FSDirectory.open(any(Path.class)))
                       .thenThrow(new ThreadInterruptedException(new InterruptedException()));

            assertThatThrownBy(() -> engines.open(config))
                    .isInstanceOf(InterruptedIOException.class)
                    .hasMessageContaining("was stopped");
        }

        assertThat(Thread.interrupted()).as("the stop is still there to be seen").isTrue();
        assertThat(Set.of(indexDirectory.list()))
                .as("nothing on disk was discarded for a stop")
                .containsExactlyInAnyOrderElementsOf(before);
    }

    @Test
    public void aReindexThatLuceneStopsEndsAsStoppedRatherThanSkippingTheFile() throws Exception {
        reindexStoppedBy(new ThreadInterruptedException(new InterruptedException()));
    }

    @Test
    public void aReindexWhoseFileChannelAStopClosedEndsAsStopped() throws Exception {
        reindexStoppedBy(new ClosedByInterruptException());
    }

    /** A reindex in which reading the middle file is cut short by {@code stop}. */
    private void reindexStoppedBy(Exception stop) throws IOException {
        Files.writeString(project.toPath().resolve("aaa.txt"), "the first file");
        Files.writeString(project.toPath().resolve("mmm.txt"), "the file being read at the stop");
        Files.writeString(project.toPath().resolve("zzz.txt"), "the last file");
        ContextEngine engine = engines.open(config);

        try (MockedStatic<SearchIndex> indexes = mockStatic(SearchIndex.class, CALLS_REAL_METHODS)) {
            indexes.when(() -> SearchIndex.checksumOf(argThat(file -> file != null
                                                              && file.getName().equals("mmm.txt"))))
                   .thenThrow(stop);

            assertThatThrownBy(engine::reindex)
                    .isInstanceOf(InterruptedIOException.class)
                    .hasMessageContaining("mmm.txt")
                    .hasCause(stop);
        }

        assertThat(Thread.interrupted()).as("the stop is still there to be seen").isTrue();
    }
}
