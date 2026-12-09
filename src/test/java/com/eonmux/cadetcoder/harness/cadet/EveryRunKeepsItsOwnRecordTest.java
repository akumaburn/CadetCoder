package com.eonmux.cadetcoder.harness.cadet;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.harness.tools.ToolSession;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A run's ledger is the only evidence there is that anything it did really happened, and it is worth
 * nothing if a later run writes over it.
 *
 * <p>The obvious naming -- one directory per project, or one per second -- loses exactly the runs
 * worth comparing: the second attempt at a task overwrites the first, and two runs started together
 * append into each other's ledger, which breaks the hash chain that certification depends on. These
 * tests fix the record inside the project, unique per run, present before anything writes to it, and
 * invisible to the agent looking at its own workspace -- a record that showed up in the observation
 * would make every run's own writing look like the world changing under it.</p>
 */
class EveryRunKeepsItsOwnRecordTest {

    /** What a walk of the project skips, as a run of the program skips it by default. */
    private static final ProjectTreeWalk TREE_WALK =
            new ProjectTreeWalk(new Configuration().getIndexing());

    /** How many records to make at once when asking whether two runs can collide. */
    private static final int AT_ONCE = 50;

    /** When the runs in these tests begin, read in UTC; every one begins in the same second. */
    private final TestClock clock = TestClock.at(Instant.parse("2026-03-01T09:15:30Z"));

    @Test
    void theRecordOfARunIsKeptInsideTheProjectItWasRunAgainst(@TempDir Path project) {
        RunRecord record = RunRecord.under(project, clock);

        assertThat(record.directory()).startsWith(project.resolve(RunRecord.RUNS));
    }

    @Test
    void aRecordIsThereToBeWrittenToBeforeTheRunStarts(@TempDir Path project) throws IOException {
        RunRecord record = RunRecord.under(project, clock);

        assertThat(Files.isDirectory(record.directory())).isTrue();
        Files.writeString(record.ledger(), "{}");
        assertThat(Files.readString(record.ledger())).isEqualTo("{}");
    }

    @Test
    void twoRunsStartedInTheSameSecondDoNotShareARecord(@TempDir Path project) {
        Set<Path> kept = new LinkedHashSet<>();
        for (int made = 0; made < AT_ONCE; made++) {
            kept.add(RunRecord.under(project, clock).directory());
        }

        assertThat(kept).hasSize(AT_ONCE);
    }

    @Test
    void whatARunEstablishesIsFoundUnderTheNamesTheRestOfTheSystemAlreadyUses(
            @TempDir Path project) {
        RunRecord record = RunRecord.under(project, clock);

        assertThat(record.ledger()).isEqualTo(record.directory().resolve(ToolSession.LEDGER_NAME));
        assertThat(record.beliefs()).isEqualTo(record.directory().resolve(ToolSession.BELIEFS_NAME));
        assertThat(record.notes()).isEqualTo(record.directory().resolve(ToolSession.NOTES_NAME));
    }

    @Test
    void aRecordIsNamedAfterTheMomentTheRunBegan(@TempDir Path project) {
        String name = RunRecord.under(project, clock).name();

        assertThat(name).matches("20260301-091530-.+");
    }

    @Test
    void theMomentInTheNameIsTheClocksOwnLocalTime(@TempDir Path project) {
        String name = RunRecord.under(project, clock.withZone(ZoneOffset.ofHours(2))).name();

        assertThat(name).startsWith("20260301-111530-");
    }

    @Test
    void theRecordIsNoPartOfTheWorkspaceTheAgentIsShown(@TempDir Path project) throws IOException {
        Files.writeString(project.resolve("pom.xml"), "<project/>");
        WorkspaceTree before = WorkspaceTree.of(project, TREE_WALK);

        RunRecord record = RunRecord.under(project, clock);
        Files.writeString(record.ledger(), "{\"kind\":\"reset\"}");

        WorkspaceTree after = WorkspaceTree.of(project, TREE_WALK);
        assertThat(after.paths()).containsExactlyElementsOf(before.paths());
        assertThat(after.digest()).isEqualTo(before.digest());
    }

    @Test
    void aProjectThatIsNotThereIsRefusedRatherThanConjuredIntoExistence(@TempDir Path project) {
        Path missing = project.resolve("nowhere");

        assertThatThrownBy(() -> RunRecord.under(missing, clock))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nowhere");
        assertThat(Files.exists(missing)).isFalse();
    }

    @Test
    void aRecordWithoutADirectoryIsRefusedWhereItIsMadeRatherThanWhereItIsUsed() {
        assertThatThrownBy(() -> new RunRecord(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
