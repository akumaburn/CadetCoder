package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins which registered names are offered for one that names nothing, and in what order.
 */
public class CommandNameSuggestionsTest {

    private static final Set<String> KNOWN = Set.of("read", "write", "commit", "rebase", "ls");

    @Test
    public void aSwapOfTwoAdjacentLettersCountsAsOneEdit() {
        assertThat(CommandNameSuggestions.suggest("raed", KNOWN, 3)).containsExactly("read");
    }

    @Test
    public void prefixMatchesComeBeforeNearMisses() {
        Set<String> known = Set.of("rea", "reads", "rend");

        assertThat(CommandNameSuggestions.suggest("read", known, 3))
                .containsExactly("rea", "reads", "rend");
    }

    @Test
    public void nearMissesAreOrderedByDistance() {
        Set<String> known = Set.of("commxx", "commix");

        assertThat(CommandNameSuggestions.suggest("commit", known, 3))
                .containsExactly("commix", "commxx");
    }

    @Test
    public void theTypedNameIsComparedTrimmedAndLowerCased() {
        assertThat(CommandNameSuggestions.suggest("  WRIT ", KNOWN, 3)).containsExactly("write");
    }

    @Test
    public void noMoreThanTheLimitIsReturned() {
        Set<String> known = Set.of("rea", "reads", "ready");

        assertThat(CommandNameSuggestions.suggest("read", known, 2)).hasSize(2);
    }

    @Test
    public void nothingIsSuggestedForABlankNameNoNamesOrNoRoom() {
        assertThat(CommandNameSuggestions.suggest(" ", KNOWN, 3)).isEmpty();
        assertThat(CommandNameSuggestions.suggest(null, KNOWN, 3)).isEmpty();
        assertThat(CommandNameSuggestions.suggest("read", null, 3)).isEmpty();
        assertThat(CommandNameSuggestions.suggest("read", KNOWN, 0)).isEmpty();
    }

    @Test
    public void aNameFarFromEveryCommandHasNoSuggestion() {
        assertThat(CommandNameSuggestions.suggest("zzzzzzzzzz", KNOWN, 3)).isEmpty();
    }
}
