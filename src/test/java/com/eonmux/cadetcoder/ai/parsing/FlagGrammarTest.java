package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

class FlagGrammarTest {

    private static final FlagGrammar POSIX = FlagGrammar.posix(
        Map.of("-a", "all", "-l", "long"),
        Map.of("--depth", "depth", "-n", "count"));

    private static final FlagGrammar LONG_JOINS_ONLY = FlagGrammar.longJoinsOnly(
        Map.of("-i", "ignore-case"),
        Map.of("--path", "path", "-p", "path"));

    @Test
    void switchesAndValueFlagsAreSeparatedFromPositionals() {
        FlagGrammar.Reading reading = POSIX.read(new String[] {"src", "-a", "--depth", "2", "docs"});

        assertThat(reading.positionals()).containsExactly("src", "docs");
        assertThat(reading.flags()).containsExactly(entry("all", true), entry("depth", "2"));
    }

    @Test
    void aLongValueFlagMayBeJoinedToItsValue() {
        assertThat(POSIX.read(new String[] {"--depth=3"}).flags()).containsExactly(entry("depth", "3"));
    }

    @Test
    void aBundleOfShortSwitchesSetsEachOfThem() {
        assertThat(POSIX.read(new String[] {"-al"}).flags()).containsOnly(entry("all", true), entry("long", true));
    }

    @Test
    void anUnknownFlagIsDroppedRatherThanTakenForAPositional() {
        FlagGrammar.Reading reading = POSIX.read(new String[] {"--nope", "src"});

        assertThat(reading.positionals()).containsExactly("src");
        assertThat(reading.flags()).isEmpty();
    }

    @Test
    void everythingAfterTheEndOfFlagsIsAPositional() {
        FlagGrammar.Reading reading = POSIX.read(new String[] {"-a", "--", "-pattern", "-l"});

        assertThat(reading.positionals()).containsExactly("-pattern", "-l");
        assertThat(reading.flags()).containsExactly(entry("all", true));
    }

    @Test
    void theLastValueWrittenWins() {
        assertThat(LONG_JOINS_ONLY.read(new String[] {"--path", "a", "-p", "b"}).flags())
            .containsExactly(entry("path", "b"));
    }

    @Test
    void aShortFlagJoinedToItsValueIsNotReadWhenOnlyLongFlagsJoin() {
        FlagGrammar.Reading reading = LONG_JOINS_ONLY.read(new String[] {"-p=src", "--path=lib"});

        assertThat(reading.flags()).containsExactly(entry("path", "lib"));
    }

    @Test
    void aValueFlagAtTheEndOfTheLineHasNoValue() {
        assertThat(POSIX.read(new String[] {"--depth"}).flags()).isEmpty();
    }

    @Test
    void theReadingCannotBeChanged() {
        FlagGrammar.Reading reading = POSIX.read(new String[] {"src"});

        assertThat(reading.flags()).isUnmodifiable();
        assertThat(reading.positionals()).isUnmodifiable();
    }
}
