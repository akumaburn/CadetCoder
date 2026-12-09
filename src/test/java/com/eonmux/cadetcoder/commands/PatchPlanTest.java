package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.patch.PatchParse;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Working a patch out file by file before anything is written.
 */
public class PatchPlanTest {

    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    private final ReadBeforeEdit reads = new ReadBeforeEdit();

    private TestOutputCapture output;
    private String            wasWorkingDir;
    private Safeguards        safeguards;

    @Before
    public void setUp() {
        wasWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.getRoot().getAbsolutePath());
        output = new TestOutputCapture();
        output.startCapture();

        TestServices services = TestServices.create();
        services.settings().getUi().setColorEnabled(false);
        services.settings().getSecurity().setAllowOutsideProject(true);
        safeguards = services.services().safeguards();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        System.setProperty("user.dir", wasWorkingDir);
    }

    private Path file(String name, String contents) throws Exception {
        Path file = project.getRoot().toPath().resolve(name);
        Files.writeString(file, contents);
        return file;
    }

    private PatchPlan plan(String patch) {
        return PatchPlan.workOut(PatchParse.read(patch),
                                 target -> ProjectFile.reasonNotToWrite(null, target, safeguards),
                                 reads);
    }

    @Test
    public void anEditThatFitsIsWorkedOutWithoutWritingIt() throws Exception {
        Path notes = file("notes.txt", "one\ntwo\n");

        PatchPlan plan = plan("--- a/notes.txt\n+++ b/notes.txt\n@@ -1,2 +1,2 @@\n one\n-two\n+TWO\n");

        assertThat(plan.isRefused()).isFalse();
        assertThat(plan.changes()).hasSize(1);
        PatchPlan.Intended change = plan.changes().get(0);
        assertThat(change.text()).isEqualTo("one\nTWO\n");
        assertThat(change.verb()).isEqualTo("patch");
        assertThat(change.name()).isEqualTo("notes.txt");
        assertThat(Files.readString(notes)).isEqualTo("one\ntwo\n");
    }

    @Test
    public void aFileThePatchAddsReadsAsAnAddition() {
        PatchPlan plan = plan("--- /dev/null\n+++ b/fresh.txt\n@@ -0,0 +1,1 @@\n+hello\n");

        assertThat(plan.changes()).singleElement()
                                  .satisfies(change -> assertThat(change.verb()).isEqualTo("add"));
    }

    @Test
    public void aFileThePatchRemovesReadsAsARemoval() throws Exception {
        file("old.txt", "bye\n");

        PatchPlan plan = plan("--- a/old.txt\n+++ /dev/null\n@@ -1,1 +0,0 @@\n-bye\n");

        assertThat(plan.changes()).singleElement()
                                  .satisfies(change -> assertThat(change.verb()).isEqualTo("remove"));
    }

    @Test
    public void aFileThatIsNotThereRefusesTheWholePatchNamingIt() throws Exception {
        file("here.txt", "a\n");

        PatchPlan plan = plan("--- a/here.txt\n+++ b/here.txt\n@@ -1,1 +1,1 @@\n-a\n+b\n"
                              + "--- a/gone.txt\n+++ b/gone.txt\n@@ -1,1 +1,1 @@\n-a\n+b\n");

        assertThat(plan.isRefused()).isTrue();
        assertThat(plan.refusal()).isEqualTo("gone.txt: There is no such file to patch.");
        assertThat(plan.changes()).isEmpty();
    }

    @Test
    public void twoSectionsForOneFileAreWorkedOutAsOneChange() throws Exception {
        file("twice.txt", "a\nb\nc\nd\ne\nf\ng\nh\n");

        PatchPlan plan = plan("--- a/twice.txt\n+++ b/twice.txt\n@@ -1,1 +1,1 @@\n-a\n+A\n"
                              + "--- a/twice.txt\n+++ b/twice.txt\n@@ -8,1 +8,1 @@\n-h\n+H\n");

        assertThat(plan.changes()).singleElement()
                                  .satisfies(change -> assertThat(change.text())
                                          .isEqualTo("A\nb\nc\nd\ne\nf\ng\nH\n"));
    }

    @Test
    public void anIntendedChangeKeepsItsOwnCopyOfTheOffsets() {
        List<String> offsets = new java.util.ArrayList<>(List.of("Hunk #1 succeeded at 3"));
        PatchPlan.Intended change = new PatchPlan.Intended(Path.of("x.txt"), true, "", offsets);

        offsets.clear();

        assertThat(change.offsets()).containsExactly("Hunk #1 succeeded at 3");
    }

    @Test
    public void carryingOutAChangeWritesTheFile() throws Exception {
        Path target = project.getRoot().toPath().resolve("deep/dir/new.txt");
        PatchPlan.Intended change = new PatchPlan.Intended(target, false, "content\n", List.of());

        change.carryOut(reads);

        assertThat(Files.readString(target)).isEqualTo("content\n");
    }

    @Test
    public void carryingOutARemovalDeletesTheFile() throws Exception {
        Path target = file("doomed.txt", "x");
        PatchPlan.Intended change = new PatchPlan.Intended(target, true, null, List.of());

        change.carryOut(reads);

        assertThat(target).doesNotExist();
    }
}
