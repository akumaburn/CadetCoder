package com.eonmux.cadetcoder.ai;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How the model's answer to a question asked for the user is read. */
class StandInAnswerTest {

    @Test
    void aconfirmationIsAnsweredYesOrNoWithItsReason() {
        StandInAnswer.Answer answer =
                StandInReply.read("**ANSWER:** Yes.\nBECAUSE: it edits one line.", StandInAnswer.Question.CONFIRMATION).orElseThrow();

        assertThat(answer.text()).isEqualTo("yes");
        assertThat(answer.reason()).isEqualTo("it edits one line.");
    }

    @Test
    void aconfirmationAnsweredWithAnythingElseHasNoAnswer() {
        assertThat(StandInReply.read("ANSWER: probably\nBECAUSE: unsure", StandInAnswer.Question.CONFIRMATION)).isEmpty();
    }

    @Test
    void ananswerThatIsNotSaidFirstIsNotRead() {
        assertThat(StandInReply.read("Let me think.\nANSWER: yes", StandInAnswer.Question.CONFIRMATION)).isEmpty();
    }

    @Test
    void aquestionThatIsNotAconfirmationTakesTheAnswerAsGiven() {
        assertThat(StandInReply.read("ANSWER: 2\nBECAUSE: the source file", StandInAnswer.Question.OPEN).orElseThrow()
                                .text()).isEqualTo("2");
    }
}
