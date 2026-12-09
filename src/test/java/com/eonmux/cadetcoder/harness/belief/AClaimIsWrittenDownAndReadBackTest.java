package com.eonmux.cadetcoder.harness.belief;

import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a claim says, how it is written to the log, and how the beliefs read when shown.
 *
 * <p>A claim is checked once, where it is made, so a store never holds one that says nothing. The
 * log is the store's only memory, so a line it cannot apply stops the replay and says which line,
 * rather than leaving the store half rebuilt.</p>
 */
public class AClaimIsWrittenDownAndReadBackTest {

    @Rule
    public TemporaryFolder workspace = new TemporaryFolder();

    @Test
    public void aClaimIsKeptWithoutTheSpaceAroundIt() {
        Claim claim = new Claim("  the door is locked \n", List.of(3), List.of("map"));

        assertThat(claim.text()).isEqualTo("the door is locked");
    }

    @Test
    public void aClaimThatSaysNothingIsRefused() {
        assertThatThrownBy(() -> new Claim("   ", List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("a belief has to say something");
    }

    @Test
    public void aClaimDoesNotChangeWhenTheListsItWasMadeFromDo() {
        List<Integer> evidence = new ArrayList<>(List.of(1, 2));
        Claim         claim    = new Claim("x", evidence, List.of());

        evidence.add(3);

        assertThat(claim.evidence()).containsExactly(1, 2);
    }

    @Test
    public void eventsComeBackFromTheLogInTheOrderTheyWereWritten() throws IOException {
        BeliefLog log = new BeliefLog(workspace.newFolder("ws").toPath().resolve("beliefs.jsonl"));
        log.append(BeliefEvent.claimed("B1", new Claim("first", List.of(1), List.of()), 4, null));
        log.append(BeliefEvent.asked("B2", "second?", 5, List.of("q")));
        List<BeliefEvent> replayed = new ArrayList<>();

        log.replay(replayed::add);

        assertThat(replayed).extracting(BeliefEvent::id).containsExactly("B1", "B2");
        assertThat(replayed.get(0).text()).isEqualTo("first");
        assertThat(replayed.get(1).kind()).isEqualTo(BeliefEventKind.ADD);
    }

    @Test
    public void aLogThatWasNeverWrittenReplaysNothing() throws IOException {
        BeliefLog         log      = new BeliefLog(workspace.newFolder("empty").toPath()
                                                            .resolve("beliefs.jsonl"));
        List<BeliefEvent> replayed = new ArrayList<>();

        log.replay(replayed::add);

        assertThat(replayed).isEmpty();
    }

    @Test
    public void theDirectoryForTheLogIsMadeWhenTheLogIs() throws IOException {
        Path file = workspace.getRoot().toPath().resolve("deep").resolve("er").resolve("b.jsonl");

        BeliefLog log = new BeliefLog(file);

        assertThat(log.path()).isEqualTo(file);
        assertThat(Files.isDirectory(file.getParent())).isTrue();
    }

    @Test
    public void aTornLineStopsTheReplayAndSaysWhichLine() throws IOException {
        Path      file = workspace.newFolder("torn").toPath().resolve("beliefs.jsonl");
        BeliefLog log  = new BeliefLog(file);
        log.append(BeliefEvent.asked("B1", "is it?", 0, List.of()));
        Files.writeString(file, "[1, 2]" + System.lineSeparator(), StandardCharsets.UTF_8,
                          java.nio.file.StandardOpenOption.APPEND);

        assertThatThrownBy(() -> log.replay(event -> { }))
                .isInstanceOf(BeliefStoreException.class)
                .hasMessage("belief log line 2 cannot be applied: the line is not a record");
    }

    @Test
    public void anEmptyStoreIsShownWithEverySectionThatIsAlwaysShown() throws IOException {
        BeliefStore store = new BeliefStore(workspace.newFolder("view").toPath()
                                                     .resolve("beliefs.jsonl"),
                                            TestClock.standing());

        String view = BeliefView.render(store);

        assertThat(view.split(System.lineSeparator())).containsExactly(
                "# Beliefs", "", "## Active (0)", "", "## Open questions (0)", "",
                "## Graveyard (0; most recent 0)");
    }

    @Test
    public void aClaimWithNoEvidenceIsMarkedAsSuchWhenShown() throws IOException {
        BeliefStore store = new BeliefStore(workspace.newFolder("marked").toPath()
                                                     .resolve("beliefs.jsonl"),
                                            TestClock.standing());
        store.claim("the floor is lava", 0, List.of(), List.of());

        String view = BeliefView.render(store);

        assertThat(view).contains("- B1: the floor is lava [NO EVIDENCE]");
    }
}
