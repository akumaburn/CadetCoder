package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.ContextConfig;
import com.eonmux.cadetcoder.config.IndexingConfig;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A session that outlives the project's last edit still searches what the project now says.
 *
 * <p><b>The defect</b>: {@code ensureIndexed} guarded on a boolean set the first time anything
 * indexed, so an interactive shell indexed the project when it opened and never again. Every file
 * written afterwards -- by the user's editor, or by this tool's own {@code write} and {@code edit}
 * -- was missing from {@code search} and from the context handed to the model, for as long as the
 * session lasted. {@code indexing.refreshIntervalMinutes} named the cure and nothing read it, so
 * there was also no way to ask for one.</p>
 */
public class AlongSessionDoesNotSearchAstaleIndexTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TestOutputCapture output;
    private String            wasWorkingDir;
    private File              project;
    private File              indexDirectory;
    private IndexingConfig indexing;
    private Configuration     config;

    private final OpenedEngines engines = new OpenedEngines();
    private final ManualTicker  ticker  = ManualTicker.standing();

    @Before
    public void setUp() throws Exception {
        output         = new TestOutputCapture();
        wasWorkingDir  = System.getProperty("user.dir");
        project        = folder.newFolder("test-project");
        indexDirectory = folder.newFolder("index-" + System.nanoTime());
        System.setProperty("user.dir", project.getAbsolutePath());
    }

    @After
    public void tearDown() {
        output.restore();
        if (wasWorkingDir != null) {
            System.setProperty("user.dir", wasWorkingDir);
        }
        engines.close();
    }

    private void configure(int refreshIntervalMinutes) throws IOException {
        config = TestServices.create(folder.newFolder().toPath()).settings();
        indexing = config.getIndexing();
        indexing.setEnabled(true);
        indexing.setIndexLocation(indexDirectory.getAbsolutePath());
        indexing.setRefreshIntervalMinutes(refreshIntervalMinutes);
        ContextConfig context = config.getContext();
        context.setMaxFiles(50);
    }

    @Test
    public void afileWrittenAfterTheSessionStartedIsFoundOnceTheIntervalHasPassed() throws Exception {
        Files.writeString(project.toPath().resolve("first.txt"), "the opening file");
        configure(60);

        ContextEngine engine = engines.open(config, ticker);
        engine.ensureIndexed();

        Files.writeString(project.toPath().resolve("second.txt"), "written while the shell was open");

        ticker.advance(Duration.ofMinutes(59));
        assertThat(engine.searchRelevantSnippets("shell"))
                .as("nothing is re-read before the interval the user configured")
                .isEmpty();

        ticker.advance(Duration.ofMinutes(1));
        assertThat(engine.searchRelevantSnippets("shell"))
                .as("once it has passed, a search sees what the project now holds")
                .isNotEmpty();
    }

    @Test
    public void anIntervalOfZeroIndexesOnceAndThenLeavesTheProjectAlone() throws Exception {
        Files.writeString(project.toPath().resolve("first.txt"), "the opening file");
        configure(0);

        ContextEngine engine = engines.open(config, ticker);
        engine.ensureIndexed();
        Files.writeString(project.toPath().resolve("second.txt"), "written while the shell was open");

        ticker.advance(Duration.ofDays(3650));
        assertThat(engine.searchRelevantSnippets("shell"))
                .as("zero means 'index once', which is what the flag used to do to everyone")
                .isEmpty();
    }

    @Test
    public void indexingSwitchedOffStaysOffHoweverLongTheSessionRuns() throws Exception {
        Files.writeString(project.toPath().resolve("first.txt"), "the opening file");
        configure(1);

        ContextEngine engine = engines.open(config, ticker);
        indexing.setEnabled(false);

        ticker.advance(Duration.ofMinutes(10));
        assertThat(engine.searchRelevantSnippets("opening"))
                .as("the refresh interval does not switch indexing back on")
                .isEmpty();
    }
}
