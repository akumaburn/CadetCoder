package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which replies to a yes/no question of the {@code suggest} dialogue are a yes.
 */
public class YesAnswerTest {

    @Test
    public void wholeAffirmativesAreYes() {
        assertThat(YesAnswer.in("yes")).isTrue();
        assertThat(YesAnswer.in(" Y ")).isTrue();
        assertThat(YesAnswer.in("Yeah")).isTrue();
        assertThat(YesAnswer.in("yep")).isTrue();
    }

    @Test
    public void aReplyThatBeginsWithYesAsAWordIsYes() {
        assertThat(YesAnswer.in("yes please")).isTrue();
        assertThat(YesAnswer.in("y go ahead")).isTrue();
    }

    @Test
    public void aReplyThatOnlyContainsTheLettersIsNotYes() {
        assertThat(YesAnswer.in("yesterday")).isFalse();
        assertThat(YesAnswer.in("maybe yes")).isFalse();
    }

    @Test
    public void noReplyIsNotYes() {
        assertThat(YesAnswer.in(null)).isFalse();
        assertThat(YesAnswer.in("")).isFalse();
    }
}
