package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.RefactoredCodeWriter.CodeBlock;
import com.eonmux.cadetcoder.test.ProjectFolder;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

public class RefactoredCodeWriterTest {

    @Rule
    public TemporaryFolder folder = new ProjectFolder();

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void aHeaderLineNamesTheBlockAfterIt() {
        assertThat(RefactoredCodeWriter.blocksIn("src/Foo.java\n```java\nclass Foo {}\n```"))
                .containsExactly(new CodeBlock("src/Foo.java", "class Foo {}\n", true));
    }

    @Test
    public void aHeaderNamesOnlyTheNextBlock() {
        assertThat(RefactoredCodeWriter.blocksIn("Foo.java\n```\na\n```\n```\nb\n```"))
                .containsExactly(new CodeBlock("Foo.java", "a\n", true),
                                 new CodeBlock(null, "b\n", true));
    }

    @Test
    public void aBlockLeftOpenComesLastMarkedAsNotClosed() {
        assertThat(RefactoredCodeWriter.blocksIn("```\nx\r\ny"))
                .containsExactly(new CodeBlock(null, "x\ny\n", false));
    }

    @Test
    public void proseIsNeitherAHeaderNorABlock() {
        assertThat(RefactoredCodeWriter.blocksIn("Here is the refactored code.")).isEmpty();
    }

    @Test
    public void aFileNameOrAPathLooksLikeAHeader() {
        assertThat(RefactoredCodeWriter.looksLikeFilePath("  Foo.kt ")).isTrue();
        assertThat(RefactoredCodeWriter.looksLikeFilePath("src/main")).isTrue();
        assertThat(RefactoredCodeWriter.looksLikeFilePath("two words.java")).isFalse();
        assertThat(RefactoredCodeWriter.looksLikeFilePath(".gitignore")).isFalse();
        assertThat(RefactoredCodeWriter.looksLikeFilePath("```java")).isFalse();
    }

    @Test
    public void pathsWrittenDifferentlyForTheSameFileAreTheSame() {
        assertThat(RefactoredCodeWriter.samePath("/tmp/a/../b/F.java", "/tmp/b/F.java")).isTrue();
        assertThat(RefactoredCodeWriter.samePath("/tmp/b/F.java", "/tmp/b/G.java")).isFalse();
        assertThat(RefactoredCodeWriter.samePath(null, "/tmp/b/F.java")).isFalse();
    }

    @Test
    public void theFirstBlockForTheTargetIsWritten() throws Exception {
        Path target = folder.newFile("Target.java").toPath();
        String reply = target + "\n```java\nclass Target { int x; }\n```\n```\nclass Second {}\n```";

        int written = writer(target).writeFrom(reply);

        assertThat(written).isEqualTo(1);
        assertThat(Files.readString(target)).isEqualTo("class Target { int x; }\n");
        assertThat(output.getAllOutput()).contains("Applied refactoring to " + target);
    }

    @Test
    public void aBlockForAnotherFileIsRefusedAndNothingIsWritten() throws Exception {
        Path target = folder.newFile("Target.java").toPath();
        Files.writeString(target, "original");

        int written = writer(target)
                .writeFrom("Other.java\n```\nclass Other {}\n```");

        assertThat(written).isZero();
        assertThat(Files.readString(target)).isEqualTo("original");
        assertThat(output.getAllOutput()).contains("Skipping refactoring block for unexpected file 'Other.java'");
    }

    @Test
    public void anUnclosedBlockIsReportedAndNotWritten() throws Exception {
        Path target = folder.newFile("Target.java").toPath();
        Files.writeString(target, "original");

        int written = writer(target).writeFrom("```\nclass Target {");

        assertThat(written).isZero();
        assertThat(Files.readString(target)).isEqualTo("original");
        assertThat(output.getAllOutput())
                .contains("Incomplete code block in AI response: file " + target + " was not fully defined");
    }

    /** A writer for the target, held to the rules of a run in the test's project folder. */
    private static RefactoredCodeWriter writer(Path target) {
        return new RefactoredCodeWriter(target.toString(),
                                        new FileQuestion(TestServices.create().services().safeguards()));
    }
}
