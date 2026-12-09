package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** What the wording of a prompt says about who it is for and what it asks. */
class QuestionWordingTest {

    @Test
    void aConfirmationWithAThirdWayOutIsStillAConfirmation() {
        assertThat(QuestionWording.isConfirmation("apply these changes? (yes/no/modify)")).isTrue();
    }

    @Test
    void theShortConfirmationFormIsRecognised() {
        assertThat(QuestionWording.isConfirmation("proceed? (y/n)")).isTrue();
    }

    @Test
    void aFreeTextQuestionIsNotAConfirmation() {
        assertThat(QuestionWording.isConfirmation("what file should be explained?")).isFalse();
    }

    @Test
    void aPromptNamingBothYesAndNoMentionsThem() {
        assertThat(QuestionWording.mentionsYesAndNo("should we proceed: yes or no?")).isTrue();
        assertThat(QuestionWording.mentionsYesAndNo("say yes when ready")).isFalse();
    }

    @Test
    void aFileSelectionReadsAsAQuestionForTheUser() {
        assertThat(QuestionWording.readsAsAQuestionForTheUser(
                "Which file would you like to analyze? Please specify the number or full path."))
                .isTrue();
    }

    @Test
    void aPromptAskingForAnActionBlockIsForTheModelEvenWhenItQuotesTheUser() {
        assertThat(QuestionWording.readsAsAQuestionForTheUser(
                "The user said: please specify the config format. Reply with an ACTION_START block."))
                .isFalse();
    }

    @Test
    void aBlankOrMissingPromptIsNotAQuestion() {
        assertThat(QuestionWording.readsAsAQuestionForTheUser(null)).isFalse();
        assertThat(QuestionWording.readsAsAQuestionForTheUser("   ")).isFalse();
    }

    @Test
    void multipleFilesReadAsAQuestionOnlyWhenANumberIsAskedFor() {
        assertThat(QuestionWording.readsAsAQuestionForTheUser("Found multiple files. Give a number."))
                .isTrue();
        assertThat(QuestionWording.readsAsAQuestionForTheUser("Found multiple files."))
                .isFalse();
    }
}
