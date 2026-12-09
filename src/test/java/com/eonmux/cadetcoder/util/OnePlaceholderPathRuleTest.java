package com.eonmux.cadetcoder.util;

import com.eonmux.cadetcoder.config.IndexingConfig;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whether a path is a placeholder is one rule, for {@code grep}, {@code ls} and {@code read} alike.
 *
 * <p>A rule that asks the shape question before checking existence silently redirects a project
 * with a real {@code com/example} package -- or any directory whose name contains "placeholder" --
 * while a command that checks existence first looks exactly where it was told.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>Existence wins over shape, in every case; a path that is genuinely a stand-in still resolves
 * to something real; and a path that is neither is handed back untouched so the caller can report
 * that it does not exist.</p>
 */
public class OnePlaceholderPathRuleTest {

    /** Somewhere inside the build directory, so the walk can see it and the repo never does. */
    @Rule
    public TemporaryFolder probe = TemporaryFolder.builder()
                                                  .parentFolder(new File("target"))
                                                  .assureDeletion()
                                                  .build();

    private final List<String> warnings = new ArrayList<>();
    private final ProjectTreeWalk treeWalk = new ProjectTreeWalk(new IndexingConfig());

    /** @return the probe's root, relative to the project as the paths a command is given are */
    private Path probeRoot() {
        return probe.getRoot().toPath();
    }

    @Test
    public void aDirectoryThatExistsIsUsedExactlyAsWrittenEvenWhenItLooksLikeAnExample()
            throws IOException {
        // The last segment names a directory this project really has somewhere else, so a copy
        // that asked the shape question before the existence question would answer with that one.
        Path real = probeRoot().resolve(Paths.get("com", "example", "java"));
        Files.createDirectories(real);

        assertThat(PlaceholderPath.looksLikeStandIn(real.toString()))
                .as("this path has the shape the heuristic looks for")
                .isTrue();
        assertThat(PlaceholderPath.resolvedDirectory(real.toString(), warnings::add, treeWalk))
                .as("a directory that is really there is never redirected somewhere else")
                .isEqualTo(real.toString());
    }

    @Test
    public void aBareSourceDirectoryThatExistsIsNotTreatedAsAStandIn() {
        assertThat(Files.isDirectory(Paths.get("src")))
                .as("this project has a src directory to ask about")
                .isTrue();
        assertThat(PlaceholderPath.resolvedDirectory("src", warnings::add, treeWalk)).isEqualTo("src");
    }

    @Test
    public void aStandInIsResolvedToADirectoryThisProjectActuallyHas() {
        String resolved = PlaceholderPath.resolvedDirectory("path/to/java", warnings::add, treeWalk);

        assertThat(resolved).isNotEqualTo("path/to/java");
        assertThat(Files.isDirectory(Paths.get(resolved)))
                .as("a stand-in resolves to somewhere that exists, or it has helped nobody")
                .isTrue();
        assertThat(Paths.get(resolved).getFileName().toString()).isEqualTo("java");
    }

    @Test
    public void aPathThatIsNeitherThereNorAStandInIsHandedBackUntouched() {
        String asked = "definitely/not/here";

        assertThat(PlaceholderPath.looksLikeStandIn(asked)).isFalse();
        assertThat(PlaceholderPath.resolvedDirectory(asked, warnings::add, treeWalk)).isEqualTo(asked);
    }

    @Test
    public void everyShapeTheTwoCopiesCalledAPlaceholderStillCountsAsOne() {
        for (String shape : new String[] {"path/to/src", "src/main/java/com/example/Foo.java",
                                          "found_path/thing", "some/placeholder/dir",
                                          "a/example.txt", "/path/to/thing", "src", "test"}) {
            assertThat(PlaceholderPath.looksLikeStandIn(shape))
                    .as("%s is a placeholder for grep and ls and must stay one", shape)
                    .isTrue();
        }
    }

    @Test
    public void aBareJavaFileNameIsNoPlaceholderForTheCommandsThatSearchDirectories() {
        assertThat(PlaceholderPath.looksLikeStandIn("Foo.java"))
                .as("grep and ls report a missing Foo.java as missing, not as a placeholder")
                .isFalse();
    }

    @Test
    public void aBareJavaFileNameIsLookedForWhenItIsRead() {
        assertThat(PlaceholderPath.resolvedFile("OnePlaceholderPathRuleTest.java", warnings::add,
                                                treeWalk))
                .endsWith("util/OnePlaceholderPathRuleTest.java");
    }

    @Test
    public void aBareTestNameIsNeverLookedForAsAFile() throws IOException {
        // A file of that name exists where the walk can see it, so a read that treated the name as
        // a stand-in for a file would answer with this one.
        Files.writeString(probeRoot().resolve("test"), "probe");
        IndexingConfig seesTheBuildDirectory = new IndexingConfig();
        seesTheBuildDirectory.setExcludePatterns(new String[0]);
        ProjectTreeWalk everywhere = new ProjectTreeWalk(seesTheBuildDirectory);

        assertThat(Files.exists(Paths.get("test"))).as("the project has no ./test to read")
                                                    .isFalse();
        assertThat(PlaceholderPath.resolvedFile("test", warnings::add, everywhere))
                .isEqualTo("test");
    }

    @Test
    public void aJavaFileIsFoundInThePackageItsPathNamesWhenTheWalkCannotSeeIt() {
        IndexingConfig hidesTheSources = new IndexingConfig();
        hidesTheSources.setExcludePatterns(new String[] {"src", "target"});
        ProjectTreeWalk blind = new ProjectTreeWalk(hidesTheSources);

        String asked  = "path/to/com/eonmux/cadetcoder/util/PlaceholderPath.java";
        Path   actual = Paths.get("src/main/java/com/eonmux/cadetcoder/util/PlaceholderPath.java");

        assertThat(PlaceholderPath.resolvedFile(asked, warnings::add, blind))
                .isEqualTo(actual.toString());
    }

    @Test
    public void nothingIsResolvedWithoutAPathToResolve() {
        assertThat(PlaceholderPath.resolvedDirectory(null, warnings::add, treeWalk)).isEqualTo(".");
    }

    @Test
    public void aBareJavaFileNameIsNoDirectoryToSearchSoItIsHandedBack() {
        assertThat(PlaceholderPath.resolvedDirectory("NoFileIsCalledThis.java", warnings::add, treeWalk))
                .isEqualTo("NoFileIsCalledThis.java");
    }

    @Test
    public void aFileThatExistsIsReadExactlyAsWrittenEvenWhenItLooksLikeAnExample() throws IOException {
        Path real = probeRoot().resolve("com/example/OnePlaceholderPathRuleTest.java");
        Files.createDirectories(real.getParent());
        Files.writeString(real, "probe");

        assertThat(PlaceholderPath.resolvedFile(real.toString(), warnings::add, treeWalk))
                .isEqualTo(real.toString());
    }

    @Test
    public void anExampleFilePathIsReplacedByTheProjectsFileOfThatName() {
        String resolved = PlaceholderPath.resolvedFile("path/to/OnePlaceholderPathRuleTest.java",
                                                       warnings::add, treeWalk);

        assertThat(resolved).endsWith("util/OnePlaceholderPathRuleTest.java").doesNotStartWith("path/to");
        assertThat(warnings).isEmpty();
    }

    @Test
    public void anExampleFilePathWithNoSuchFileIsHandedBack() {
        String missing = "path/to/NoFileIsCalledThis-7f3c.txt";

        assertThat(PlaceholderPath.resolvedFile(missing, warnings::add, treeWalk)).isEqualTo(missing);
    }

    @Test
    public void aFilePathThatIsNoStandInIsHandedBackUntouched() {
        assertThat(PlaceholderPath.resolvedFile("src/main/java/Real.java", warnings::add, treeWalk))
                .isEqualTo("src/main/java/Real.java");
    }
}
