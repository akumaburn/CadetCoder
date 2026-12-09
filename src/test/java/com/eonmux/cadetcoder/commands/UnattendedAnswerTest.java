package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The answer given to a question nobody can be asked, and what is said about it. */
class UnattendedAnswerTest {

    private TestOutputCapture output;

    @BeforeEach
    void captureOutput() {
        output = new TestOutputCapture();
    }

    @AfterEach
    void restoreOutput() {
        output.restore();
    }

    @Test
    void aConfirmationIsDeclinedAndTheDeclineIsAnnounced() {
        String answer = UnattendedAnswer.chooseAndAnnounce("Overwrite the file? (yes/no)");

        assertThat(answer).isEqualTo("no");
        assertThat(output.getAllOutput()).contains("declining confirmation (safe default)");
    }

    @Test
    void aChoiceBetweenSourceAndGeneratedSiteTakesTheSource() {
        String answer = UnattendedAnswer.chooseAndAnnounce(
                "Option 1: src/main/java/App.java, option 2: target/site/App.html");

        assertThat(answer).isEqualTo("1");
        assertThat(output.getAllOutput()).contains("choosing option 1 (source code)");
    }

    @Test
    void aChoiceBetweenJavaAndHtmlNamesTheJavaSource() {
        String answer = UnattendedAnswer.chooseAndAnnounce("Option 1: App.java, option 2: App.html");

        assertThat(answer).isEqualTo("1");
        assertThat(output.getAllOutput()).contains("choosing the Java source file");
    }

    @Test
    void anyOtherNumberedChoiceTakesOptionOne() {
        String answer = UnattendedAnswer.chooseAndAnnounce("Option 1: keep, option 2: drop");

        assertThat(answer).isEqualTo("1");
        assertThat(output.getAllOutput()).contains("choosing option 1");
    }

    @Test
    void aFileSelectionTakesTheFirstFile() {
        assertThat(UnattendedAnswer.chooseAndAnnounce("Please select a file number")).isEqualTo("1");
    }

    @Test
    void aBareYesOrNoQuestionIsAnsweredNo() {
        assertThat(UnattendedAnswer.chooseAndAnnounce("Proceed, yes or no?")).isEqualTo("no");
    }

    @Test
    void aFreeTextQuestionIsLeftUnanswered() {
        String answer = UnattendedAnswer.chooseAndAnnounce("What would you like me to do?");

        assertThat(answer).isEmpty();
        assertThat(output.getAllOutput()).contains("no sensible default: leaving it unanswered");
    }

    @Test
    void aMissingQuestionIsLeftUnanswered() {
        assertThat(UnattendedAnswer.chooseAndAnnounce(null)).isEmpty();
    }
}
