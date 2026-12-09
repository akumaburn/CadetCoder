package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VerbLineTest {

    @Test
    void theVerbIsLowerCasedAndTheRestOfTheLineIsCarried() {
        VerbLine line = VerbLine.of("  READ src/Main.java  ");

        assertThat(line.verb()).isEqualTo("read");
        assertThat(line.carried()).isEqualTo("src/Main.java");
    }

    @Test
    void aBareVerbCarriesNothing() {
        assertThat(VerbLine.of("ls")).isEqualTo(new VerbLine("ls", ""));
    }

    @Test
    void anyWhitespaceEndsTheVerb() {
        assertThat(VerbLine.of("grep\tTODO").verb()).isEqualTo("grep");
    }

    @Test
    void theCarriedTextLeadsTheArguments() {
        assertThat(VerbLine.of("grep TODO").argumentsWith("src")).isEqualTo("TODO src");
    }

    @Test
    void argumentsThatRepeatTheCarriedTextAreNotDoubled() {
        VerbLine line = VerbLine.of("grep TODO");

        assertThat(line.argumentsWith("TODO src")).isEqualTo("TODO src");
        assertThat(line.argumentsWith("TODO")).isEqualTo("TODO");
    }

    @Test
    void argumentsThatOnlyStartLikeTheCarriedTextAreStillJoined() {
        assertThat(VerbLine.of("grep TODO").argumentsWith("TODOS src")).isEqualTo("TODO TODOS src");
    }

    @Test
    void eitherSideAloneIsUsedAsItIs() {
        assertThat(VerbLine.of("grep TODO").argumentsWith("")).isEqualTo("TODO");
        assertThat(VerbLine.of("ls").argumentsWith("src")).isEqualTo("src");
    }
}
