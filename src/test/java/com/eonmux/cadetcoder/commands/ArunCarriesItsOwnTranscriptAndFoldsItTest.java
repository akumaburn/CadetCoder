package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.Configuration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The transcript a run carries in its context ({@link RunTranscript}), and one fold of it
 * ({@link TranscriptFold}).
 */
class ArunCarriesItsOwnTranscriptAndFoldsItTest {

    private static final AiConfig AI = new Configuration().getAi();

    /** Measured with ratios no provider has counted. */
    private final PromptSize size = new PromptSize(new TokenCalibration());

    @Test
    void theTranscriptComesBackOutOfTheContextAsTheSameLiveList() {
        // Arrange
        Map<String, Object> context    = new HashMap<>();
        RunTranscript       transcript = new RunTranscript(List.of("User: hi"));
        context.put(RunTranscript.KEY, transcript);

        // Act
        RunTranscript found = RunTranscript.in(context).orElseThrow();
        found.entries().add("LLM: hello");

        // Assert
        assertThat(found).isSameAs(transcript);
        assertThat(transcript.entries()).containsExactly("User: hi", "LLM: hello");
    }

    @Test
    void aContextWithoutOneIsGivenOneThatStaysInIt() {
        // Arrange
        Map<String, Object> context = new HashMap<>();

        // Act
        RunTranscript started = RunTranscript.of(context);

        // Assert
        assertThat(started.entries()).isEmpty();
        assertThat(RunTranscript.in(context)).containsSame(started);
        assertThat(RunTranscript.in(null)).isEmpty();
    }

    @Test
    void theEntriesAreReadWhetherCarriedAsTheTranscriptOrAsAPlainList() {
        // Arrange
        Map<String, Object> carried = new HashMap<>();
        carried.put(RunTranscript.KEY, new RunTranscript(List.of("a")));
        Map<String, Object> plain = new HashMap<>();
        plain.put(RunTranscript.KEY, List.of("b"));

        // Act / Assert
        assertThat(RunTranscript.entriesIn(carried)).asList().containsExactly("a");
        assertThat(RunTranscript.entriesIn(plain)).asList().containsExactly("b");
        assertThat(RunTranscript.entriesIn(new HashMap<>())).isEmpty();
    }

    @Test
    void aChatStepCarriesTheExecutorsTranscriptThroughItsContext() {
        // Arrange
        Map<String, Object> map        = new HashMap<>();
        RunTranscript       transcript = new RunTranscript(List.of());
        map.put(RunTranscript.KEY, transcript);

        // Act
        ChatContext         chat  = ChatContextMap.read(map, null);
        Map<String, Object> again = ChatContextMap.of(chat);

        // Assert
        assertThat(chat.getTranscript()).containsSame(transcript);
        assertThat(again.get(RunTranscript.KEY)).isSameAs(transcript);
    }

    @Test
    void entriesAreRenderedOneLineEachAndNullsAreSkipped() {
        // Arrange
        List<String> history = new ArrayList<>(List.of("one", "two"));
        history.add(1, null);

        // Act
        String rendered = RunTranscript.render(history);

        // Assert
        assertThat(rendered).isEqualTo("one\ntwo\n");
        assertThat(RunTranscript.replyEntry("x")).isEqualTo("LLM: x");
        assertThat(RunTranscript.userEntry("y")).isEqualTo("User: y");
    }

    @Test
    void aFoldWithinItsLimitGivesUpNothing() {
        // Arrange
        List<String> transcript = List.of("head", "a", "b", "tail");

        // Act
        TranscriptFold.Folded folded = new TranscriptFold(transcript, new int[0], AI, size)
                .within(1, 3, 3, Integer.MAX_VALUE);

        // Assert
        assertThat(folded.entries()).isEqualTo(transcript);
        assertThat(folded.givenUp()).isZero();
    }

    @Test
    void aFoldGivesUpTheOldestOfTheTailAndKeepsTheTurnAndThePinned() {
        // Arrange
        List<String> transcript = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            transcript.add("entry " + i + " " + "x".repeat(400));
        }
        int[] pinned = {2};

        // Act
        TranscriptFold.Folded folded = new TranscriptFold(transcript, pinned, AI, size)
                .within(1, 8, 9, 0);

        // Assert
        assertThat(folded.entries()).first().isEqualTo(transcript.get(0));
        assertThat(folded.entries()).contains(transcript.get(2), transcript.get(9));
        assertThat(folded.entries()).doesNotContain(transcript.get(3), transcript.get(8));
        // Entry 1 sits between the head and the tail; 3 to 8 are the tail's oldest.
        assertThat(folded.givenUp()).isEqualTo(7);
        assertThat(folded.entries()).hasSize(5)
                                    .anyMatch(entry -> entry.startsWith("System: [1 earlier step "))
                                    .anyMatch(entry -> entry.startsWith("System: [6 earlier steps"));
        assertThat(folded.pinned()).containsExactly(2);
    }

    @Test
    void anEarlierFoldIsCountedForWhatItStoodFor() {
        // Arrange
        String       marker     = "System: [5 earlier steps omitted to stay within the model's "
                                  + "context window. The work they describe was done; the steps "
                                  + "below continue from it.]";
        List<String> transcript = List.of("head", marker, "a" + "x".repeat(400), "turn");

        // Act
        TranscriptFold.Folded folded = new TranscriptFold(transcript, new int[0], AI, size)
                .within(1, 3, 3, 0);

        // Assert
        assertThat(folded.givenUp()).isEqualTo(1);
        assertThat(folded.entries()).containsExactly(
                "head",
                "System: [6 earlier steps omitted to stay within the model's context window. The"
                + " work they describe was done; the steps below continue from it.]",
                "turn");
    }

    @Test
    void theFoldedResultCannotBeChangedFromOutside() {
        // Arrange
        int[]                 pinned = {0};
        TranscriptFold.Folded folded = new TranscriptFold(List.of("a"), pinned, AI, size)
                .within(1, 1, 0, Integer.MAX_VALUE);

        // Act
        folded.pinned()[0] = 42;
        pinned[0]          = 7;

        // Assert
        assertThat(folded.pinned()).containsExactly(0);
    }
}
