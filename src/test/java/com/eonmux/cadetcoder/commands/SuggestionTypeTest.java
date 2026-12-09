package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which words name a kind of suggestion, and what a caller is told when its argument is not one.
 */
public class SuggestionTypeTest {

    @Test
    public void everyKindIsKnownByItsLowerCaseName() {
        assertThat(SuggestionType.isKnown("improvements")).isTrue();
        assertThat(SuggestionType.isKnown("tests")).isTrue();
        assertThat(SuggestionType.isKnown("refactoring")).isTrue();
        assertThat(SuggestionType.isKnown("documentation")).isTrue();
        assertThat(SuggestionType.isKnown("performance")).isTrue();
    }

    @Test
    public void otherWordsAreNotKinds() {
        assertThat(SuggestionType.isKnown("TESTS")).isFalse();
        assertThat(SuggestionType.isKnown("security")).isFalse();
        assertThat(SuggestionType.isKnown(null)).isFalse();
    }

    @Test
    public void aPathGivenFirstIsCalledAPath() {
        assertThat(SuggestionType.whyNotOne("src/Main.java"))
                .isEqualTo("'src/Main.java' looks like a file path, but the first argument must be a suggestion type.");
    }

    @Test
    public void anyOtherWordIsCalledAnInvalidType() {
        assertThat(SuggestionType.whyNotOne("security")).isEqualTo("Invalid suggestion type: 'security'.");
    }
}
