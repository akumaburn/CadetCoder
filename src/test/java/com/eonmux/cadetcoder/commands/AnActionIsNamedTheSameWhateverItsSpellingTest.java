package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.AccessDeniedException;
import java.text.ParseException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What an action is called for the loop guard, what is wrong with its arguments, and what kind of
 * failure it came to: {@link ActionSignature}, {@link ActionArgumentRules} and
 * {@link ActionFailureKind}.
 */
class AnActionIsNamedTheSameWhateverItsSpellingTest {

    @Test
    void twoSpellingsOfOnePathAreOneAction() {
        // Arrange
        String spelled    = ActionSignature.of("READ", new String[] {"./src//Main.java/"});
        String normalized = ActionSignature.of("read", new String[] {"src/Main.java"});

        // Act / Assert
        assertThat(spelled).isEqualTo(normalized);
    }

    @Test
    void aSignatureReadsBackAsTheCommandAndItsArguments() {
        // Arrange
        String signature = ActionSignature.of("grep", new String[] {"needle", "  a   b "});

        // Act
        String label = ActionSignature.labelOf(signature);

        // Assert
        assertThat(label).isEqualTo("grep needle a b");
    }

    @Test
    void anArgumentWithNothingInItNormalizesToNothing() {
        assertThat(ActionSignature.normalizeArgument(null)).isEmpty();
        assertThat(ActionSignature.normalizeArgument("   ")).isEmpty();
        assertThat(ActionSignature.normalizeArgument("/")).isEqualTo("/");
        assertThat(ActionSignature.normalizeArgument("a\\b")).isEqualTo("a/b");
    }

    @Test
    void anOutcomeIsTheResultAndTheOutputItCameTo() {
        // Arrange
        String once  = ActionSignature.outcome(ActionLoopGuard.Result.SUCCEEDED, " same  text ");
        String again = ActionSignature.outcome(ActionLoopGuard.Result.SUCCEEDED, "same text");
        String fail  = ActionSignature.outcome(ActionLoopGuard.Result.FAILED, "same text");

        // Act / Assert
        assertThat(once).isEqualTo(again).startsWith("ok:");
        assertThat(fail).startsWith("fail:").isNotEqualTo(once);
    }

    @Test
    void anArgumentWithSpacesIsQuotedWhenDescribed() {
        assertThat(ActionSignature.describe("grep", new String[] {"two words", "", "one"}))
                .isEqualTo("grep \"two words\" \"\" one");
    }

    @Test
    void aCommandThatNeedsAnArgumentIsRefusedWithoutOne() {
        assertThat(ActionArgumentRules.problemWith("read", new String[0]))
                .contains("read command requires at least one argument");
        assertThat(ActionArgumentRules.problemWith("grep", null))
                .contains("grep command requires at least one argument");
    }

    @Test
    void eachCommandIsHeldToItsOwnArguments() {
        assertThat(ActionArgumentRules.problemWith("grep", new String[] {" "}))
                .contains("grep command requires a non-empty search pattern");
        assertThat(ActionArgumentRules.problemWith("write", new String[] {"file"}))
                .contains("write command requires at least two arguments: file and content");
        assertThat(ActionArgumentRules.problemWith("edit", new String[] {""}))
                .contains("edit command requires a non-empty edit request");
        assertThat(ActionArgumentRules.problemWith("find", new String[] {null}))
                .contains("File path cannot be empty for find command");
    }

    @Test
    void usableArgumentsAndUnlistedCommandsAreLetThrough() {
        assertThat(ActionArgumentRules.problemWith("write", new String[] {"f", "body"})).isEmpty();
        assertThat(ActionArgumentRules.problemWith("ls", new String[0])).isEmpty();
        assertThat(ActionArgumentRules.problemWith("ls", new String[] {""})).isEmpty();
    }

    @Test
    void theMostSpecificTypeNamesTheFailure() {
        assertThat(ActionFailureKind.of(new FileNotFoundException("x")))
                .isEqualTo(new ActionFailureKind(ActionOutcome.FILE_NOT_FOUND, "file_not_found"));
        assertThat(ActionFailureKind.of(new AccessDeniedException("x")))
                .isEqualTo(new ActionFailureKind(ActionOutcome.PERMISSION, "access_denied"));
        assertThat(ActionFailureKind.of(new IOException("x")))
                .isEqualTo(new ActionFailureKind(ActionOutcome.EXECUTION, "io_error"));
        assertThat(ActionFailureKind.of(new ParseException("x", 0)))
                .isEqualTo(new ActionFailureKind(ActionOutcome.SYNTAX, "parse_error"));
    }

    @Test
    void reflectionIsSeenThroughToWhatItHid() {
        // Arrange
        Exception hidden = new InvocationTargetException(new IllegalStateException("inner"));

        // Act
        ActionFailureKind kind = ActionFailureKind.of(hidden);

        // Assert
        assertThat(kind).isEqualTo(new ActionFailureKind(ActionOutcome.EXECUTION,
                                                         "invocation_error_IllegalStateException"));
    }

    @Test
    void aFailureNothingNamesIsUnnamed() {
        assertThat(ActionFailureKind.of(new IllegalStateException("x")))
                .isSameAs(ActionFailureKind.UNNAMED);
        assertThat(ActionFailureKind.of(new InvocationTargetException(null)))
                .isSameAs(ActionFailureKind.UNNAMED);
    }
}
