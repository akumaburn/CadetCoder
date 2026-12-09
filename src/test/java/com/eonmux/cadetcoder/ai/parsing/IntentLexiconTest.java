package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IntentLexiconTest {

    @Test
    void theCommandWhosePhrasesDominateIsTheStrongest() {
        assertThat(IntentLexicon.strongestIntentIn("grep for the pattern and locate it")).contains("grep");
    }

    @Test
    void noPhraseMeansNoIntent() {
        assertThat(IntentLexicon.strongestIntentIn("qwerty zxcv")).isEmpty();
    }

    @Test
    void strengthIsTheShareOfACommandsPhrasesUsed() {
        assertThat(IntentLexicon.strengthOf("ls the directory", "ls")).isGreaterThan(0.0);
        assertThat(IntentLexicon.strengthOf("qwerty", "ls")).isZero();
    }

    @Test
    void aCommandWithoutPhrasesHasNoStrength() {
        assertThat(IntentLexicon.strengthOf("anything at all", "frobnicate")).isZero();
    }
}
