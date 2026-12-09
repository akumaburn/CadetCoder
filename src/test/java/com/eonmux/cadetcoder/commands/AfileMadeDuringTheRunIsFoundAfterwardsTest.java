package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the project holds is re-read after it changes, rather than remembered from before.
 *
 * <p><b>The defect</b>: the walk's answer was cached for the life of the process, misses included
 * and deliberately -- and this tool writes files. An agent that looked for {@code Parser.java}
 * at step two, created it at step five and named it again at step nine was told, from the cache,
 * that the project has no such file: the miss was recorded before the file existed and nothing
 * ever removed it. The mirror image is a file that was moved or deleted, whose old path the cache
 * went on handing out. Both are silent, both last for the rest of the session, and both are worst
 * in exactly the long agentic runs the cache was added to speed up.</p>
 */
public class AfileMadeDuringTheRunIsFoundAfterwardsTest {

    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    private final ManualTicker ticker = ManualTicker.standing();
    private ProjectFileSearch  search;
    private Path               root;

    @Before
    public void setUp() {
        search = new ProjectFileSearch(new LoggingCommandSupport() { },
                                       new ProjectTreeWalk(new Configuration().getIndexing()),
                                       new FileSearchMemory(ticker));
        root   = project.getRoot().toPath();
    }

    @Test
    public void afileThatDidNotExistWhenFirstAskedAboutIsFoundOnceItDoes() throws IOException {
        assertThat(search.locate("Parser.java", root)).isNull();

        Files.createDirectories(root.resolve("src/main/java"));
        Path made = Files.writeString(root.resolve("src/main/java/Parser.java"), "class Parser {}");

        ticker.advance(Duration.ofMillis(FileSearchMemory.MISS_TTL_MILLIS));
        assertThat(search.locate("Parser.java", root))
                .as("the file is there now; the walk has to be repeated")
                .isEqualTo(made.toString());
    }

    @Test
    public void amissIsStillRememberedForTheBurstOfQuestionsThatFollowsIt() throws IOException {
        assertThat(search.locate("Parser.java", root)).isNull();

        Files.createDirectories(root.resolve("src/main/java"));
        Files.writeString(root.resolve("src/main/java/Parser.java"), "class Parser {}");

        ticker.advance(Duration.ofMillis(FileSearchMemory.MISS_TTL_MILLIS - 1));
        assertThat(search.locate("Parser.java", root))
                .as("within the window the remembered answer still stands; that is what it is for")
                .isNull();
    }

    @Test
    public void afileThatHasSinceBeenDeletedIsNotStillOfferedAtItsOldPath() throws IOException {
        Files.createDirectories(root.resolve("src"));
        Path made = Files.writeString(root.resolve("src/Gone.java"), "class Gone {}");

        assertThat(search.locate("Gone.java", root)).isEqualTo(made.toString());

        Files.delete(made);

        ticker.advance(Duration.ofMillis(1));
        assertThat(search.locate("Gone.java", root))
                .as("a path that no longer exists is not an answer, however recently it was true")
                .isNull();
    }

    @Test
    public void afileThatIsStillThereIsAnsweredWithoutWalkingAgain() throws IOException {
        Files.createDirectories(root.resolve("src"));
        Path made = Files.writeString(root.resolve("src/Stable.java"), "class Stable {}");

        assertThat(search.locate("Stable.java", root)).isEqualTo(made.toString());

        ticker.advance(Duration.ofMillis(60 * FileSearchMemory.MISS_TTL_MILLIS));
        assertThat(search.locate("Stable.java", root)).isEqualTo(made.toString());
    }

    /** Two projects are two answers; one must not be handed the other's. */
    @Test
    public void whatOneDirectoryHoldsIsNotAnAnswerAboutAnother() throws IOException {
        Path other = project.newFolder("elsewhere").toPath();
        Files.writeString(root.resolve("Only.java"), "class Only {}");

        assertThat(search.locate("Only.java", root)).isNotNull();
        assertThat(search.locate("Only.java", other)).isNull();
    }
}
