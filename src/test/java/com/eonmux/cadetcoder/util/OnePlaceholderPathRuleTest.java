package com.eonmux.cadetcoder.util;

import com.eonmux.cadetcoder.config.IndexingConfig;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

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
 * to something real; a path that is neither is handed back untouched so the caller can report that
 * it does not exist; and every relative path is a path in the project the caller names, never in
 * the directory the process started in.</p>
 *
 * <p>The project is a fixture in a temporary folder, so each answer can only come from it.</p>
 */
public class OnePlaceholderPathRuleTest {

    /** Where the fixture project keeps the Java file the stand-ins name. */
    private static final String WIDGET = "src/main/java/com/acme/parts/Widget.java";

    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    private final List<String>    warnings = new ArrayList<>();
    private final ProjectTreeWalk treeWalk = new ProjectTreeWalk(new IndexingConfig());

    private Path root;

    @Before
    public void aProjectWithSourcesAndTests() throws IOException {
        root = project.getRoot().toPath();
        Files.createDirectories(root.resolve("src/test/java"));
        Files.createDirectories(root.resolve(WIDGET).getParent());
        Files.writeString(root.resolve(WIDGET), "class Widget {}");
    }

    @Test
    public void aDirectoryThatExistsIsUsedExactlyAsWrittenEvenWhenItLooksLikeAnExample()
            throws IOException {
        // The last segment names a directory the project really has somewhere else, so a rule
        // that asked the shape question before the existence question would answer with that one.
        Files.createDirectories(root.resolve("com/example/java"));
        String asked = "com/example/java";

        assertThat(PlaceholderPath.looksLikeStandIn(asked))
                .as("this path has the shape the heuristic looks for")
                .isTrue();
        assertThat(PlaceholderPath.resolvedDirectory(asked, root, warnings::add, treeWalk))
                .as("a directory that is really there is never redirected somewhere else")
                .isEqualTo(asked);
    }

    @Test
    public void aBareSourceDirectoryThatExistsIsNotTreatedAsAStandIn() {
        assertThat(PlaceholderPath.resolvedDirectory("src", root, warnings::add, treeWalk))
                .isEqualTo("src");
    }

    @Test
    public void aStandInIsResolvedToADirectoryThisProjectActuallyHas() {
        assertThat(PlaceholderPath.resolvedDirectory("path/to/java", root, warnings::add, treeWalk))
                .isEqualTo(Paths.get("src/main/java").toString());
    }

    @Test
    public void aStandInIsResolvedInTheProjectItIsGivenAndNowhereElse() throws IOException {
        Path elsewhere = project.newFolder("elsewhere").toPath();

        assertThat(PlaceholderPath.resolvedDirectory("path/to/java", elsewhere, warnings::add,
                                                     treeWalk))
                .as("a project with no java directory has nothing to offer for one")
                .isEqualTo("path/to/java");
    }

    @Test
    public void aPathThatIsNeitherThereNorAStandInIsHandedBackUntouched() {
        String asked = "definitely/not/here";

        assertThat(PlaceholderPath.looksLikeStandIn(asked)).isFalse();
        assertThat(PlaceholderPath.resolvedDirectory(asked, root, warnings::add, treeWalk))
                .isEqualTo(asked);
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
        assertThat(PlaceholderPath.resolvedFile("Widget.java", root, warnings::add, treeWalk))
                .isEqualTo(Paths.get(WIDGET).toString());
    }

    @Test
    public void aBareTestNameIsNeverLookedForAsAFile() throws IOException {
        // A file of that name exists where the walk can see it, so a read that treated the name as
        // a stand-in for a file would answer with this one.
        Files.writeString(Files.createDirectories(root.resolve("docs")).resolve("test"), "probe");

        assertThat(PlaceholderPath.resolvedFile("test", root, warnings::add, treeWalk))
                .isEqualTo("test");
    }

    @Test
    public void aJavaFileIsFoundInThePackageItsPathNamesWhenTheWalkCannotSeeIt() {
        IndexingConfig hidesTheSources = new IndexingConfig();
        hidesTheSources.setExcludePatterns(new String[] {"src"});
        ProjectTreeWalk blind = new ProjectTreeWalk(hidesTheSources);

        assertThat(PlaceholderPath.resolvedFile("path/to/com/acme/parts/Widget.java", root,
                                                warnings::add, blind))
                .isEqualTo(Paths.get(WIDGET).toString());
    }

    @Test
    public void nothingIsResolvedWithoutAPathToResolve() {
        assertThat(PlaceholderPath.resolvedDirectory(null, root, warnings::add, treeWalk))
                .isEqualTo(".");
    }

    @Test
    public void aBareJavaFileNameIsNoDirectoryToSearchSoItIsHandedBack() {
        assertThat(PlaceholderPath.resolvedDirectory("Widget.java", root, warnings::add, treeWalk))
                .isEqualTo("Widget.java");
    }

    @Test
    public void aFileThatExistsIsReadExactlyAsWrittenEvenWhenItLooksLikeAnExample() throws IOException {
        Path real = root.resolve("com/example/Widget.java");
        Files.createDirectories(real.getParent());
        Files.writeString(real, "probe");

        assertThat(PlaceholderPath.resolvedFile("com/example/Widget.java", root, warnings::add,
                                                treeWalk))
                .isEqualTo("com/example/Widget.java");
        assertThat(PlaceholderPath.resolvedFile(real.toString(), root, warnings::add, treeWalk))
                .isEqualTo(real.toString());
    }

    @Test
    public void anExampleFilePathIsReplacedByTheProjectsFileOfThatName() {
        assertThat(PlaceholderPath.resolvedFile("path/to/Widget.java", root, warnings::add,
                                                treeWalk))
                .isEqualTo(Paths.get(WIDGET).toString());
        assertThat(warnings).isEmpty();
    }

    @Test
    public void anExampleFilePathWithNoSuchFileIsHandedBack() {
        String missing = "path/to/NoFileIsCalledThis-7f3c.txt";

        assertThat(PlaceholderPath.resolvedFile(missing, root, warnings::add, treeWalk))
                .isEqualTo(missing);
    }

    @Test
    public void aFilePathThatIsNoStandInIsHandedBackUntouched() {
        assertThat(PlaceholderPath.resolvedFile("src/main/java/Real.java", root, warnings::add,
                                                treeWalk))
                .isEqualTo("src/main/java/Real.java");
    }
}
