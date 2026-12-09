package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.ContextConfig;
import com.eonmux.cadetcoder.config.IndexingConfig;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;

import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What it takes before the search index is emptied.
 *
 * <p><b>The defect</b>: refreshing the searcher closed the old reader and opened a new one inside
 * one {@code try}, and the recovery for that {@code try} was {@code deleteAll}. So a failure to
 * CLOSE the old reader -- which says nothing whatever about whether a new one can be opened -- went
 * straight to emptying the index, before opening had been attempted even once. The index is only
 * derived from the project, so nothing is lost for good; what is lost is the time to reindex the
 * whole of it, over a leaked file handle.</p>
 */
public class TheIndexIsOnlyThrownAwayAsAlastResortTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TestOutputCapture output;
    private String            wasWorkingDir;
    private File              project;

    private final OpenedEngines engines = new OpenedEngines();

    @Before
    public void setUp() throws Exception {
        output        = new TestOutputCapture();
        wasWorkingDir = System.getProperty("user.dir");
        project       = folder.newFolder("test-project");
    }

    @After
    public void tearDown() {
        output.restore();
        if (wasWorkingDir != null) {
            System.setProperty("user.dir", wasWorkingDir);
        }
        engines.close();
    }

    private ContextEngine engineOverAnIndexOf(String content) throws Exception {
        Configuration config = TestServices.create(folder.newFolder().toPath()).settings();
        IndexingConfig indexing = config.getIndexing();
        indexing.setEnabled(false);
        indexing.setIndexLocation(folder.newFolder("index-" + System.nanoTime()).getAbsolutePath());
        ContextConfig context = config.getContext();
        context.setMaxFiles(10);

        ContextEngine engine = engines.open(config);
        File          file   = new File(project, "indexed.txt");
        Files.writeString(file.toPath(), content);
        engine.indexFile(file);
        return engine;
    }

    private static SearchIndex indexOf(ContextEngine engine) throws Exception {
        Field field = ContextEngine.class.getDeclaredField("index");
        field.setAccessible(true);
        return (SearchIndex) field.get(engine);
    }

    private static void refresh(ContextEngine engine) throws Exception {
        Method refreshSearcher = SearchIndex.class.getDeclaredMethod("refreshSearcher");
        refreshSearcher.setAccessible(true);
        refreshSearcher.invoke(indexOf(engine));
    }

    private static Object field(ContextEngine engine, String named) throws Exception {
        Field field = SearchIndex.class.getDeclaredField(named);
        field.setAccessible(true);
        return field.get(indexOf(engine));
    }

    private static void setField(ContextEngine engine, String named, Object value) throws Exception {
        Field field = SearchIndex.class.getDeclaredField(named);
        field.setAccessible(true);
        field.set(indexOf(engine), value);
    }

    @Test
    public void areaderThatWillNotCloseDoesNotCostTheWholeIndex() throws Exception {
        ContextEngine engine = engineOverAnIndexOf("a sentence only this document contains");
        IndexWriter   writer = (IndexWriter) field(engine, "writer");
        int           before = writer.getDocStats().numDocs;
        assertThat(before).isPositive();

        DirectoryReader wontClose = mock(DirectoryReader.class);
        doThrow(new IOException("this handle is stuck")).when(wontClose).close();
        setField(engine, "reader", wontClose);

        refresh(engine);

        assertThat(writer.getDocStats().numDocs)
                .as("the index is still there; only the old reader was in trouble")
                .isEqualTo(before);
        assertThat(field(engine, "searcher"))
                .as("and the searcher was opened all the same")
                .isNotNull();
    }
}
