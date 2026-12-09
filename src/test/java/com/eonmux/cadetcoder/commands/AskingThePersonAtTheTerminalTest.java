package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.RecentRequests;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.OutputRouter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** What a step is given back when its question reaches a person who can answer it. */
class AskingThePersonAtTheTerminalTest {

    private static final String CONFIRMATION = "Apply these changes? (yes/no)";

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
    void anAcceptedAnswerIsHandedBack() {
        OutputRouter router = aPersonWhoTypes("yes");
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);

            assertThat(UserAsk.ofPerson(standIn()).getUserInput(CONFIRMATION, "")).isEqualTo("yes");
        }
    }

    @Test
    void anAnswerThatDoesNotFitIsAskedAgain() {
        OutputRouter router = aPersonWhoTypes("maybe", "no");
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);

            assertThat(UserAsk.ofPerson(standIn()).getUserInput(CONFIRMATION, "")).isEqualTo("no");
        }
        assertThat(output.getAllOutput()).contains("Please answer yes or no (or 'exit' to cancel): ");
    }

    @Test
    void typingExitCancelsTheStepInsteadOfAnsweringIt() {
        OutputRouter router = aPersonWhoTypes("exit");
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);

            assertThatThrownBy(() -> UserAsk.ofPerson(standIn()).getUserInput(CONFIRMATION, ""))
                    .isInstanceOf(InputCancelled.class)
                    .hasMessage("User cancelled input");
        }
    }

    @Test
    void aClosedInputSourceGetsTheSafeDefault() {
        OutputRouter router = aPersonWhoTypes((String) null);
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);

            assertThat(UserAsk.ofPerson(standIn()).getUserInput(CONFIRMATION, "")).isEqualTo("no");
        }
    }

    /** A question that breaks while being asked declines, rather than ending the run. */
    @Test
    void aQuestionThatBreaksWhileAskedGetsTheSafeDefault() {
        OutputRouter router = mock(OutputRouter.class);
        when(router.canPrompt()).thenReturn(true);
        when(router.getUserInput(anyString()))
                .thenThrow(new UnsupportedOperationException("the input line is gone"));
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);

            assertThat(UserAsk.ofPerson(standIn()).getUserInput(CONFIRMATION, "")).isEqualTo("no");
        }
        assertThat(output.getAllOutput()).contains("Error getting user input: the input line is gone");
    }

    private static OutputRouter aPersonWhoTypes(String first, String... rest) {
        OutputRouter router = mock(OutputRouter.class);
        when(router.getUserInput(anyString())).thenReturn(first, rest);
        when(router.canPrompt()).thenReturn(true);
        return router;
    }

    /**
     * Answers for the person as the shipped permission mode allows, which leaves every question
     * here to the person: a model asked in their place would fail.
     */
    private static StandInAnswer standIn() {
        return new StandInAnswer(new PermissionModes(new Configuration().getSecurity()),
                                 RecentRequests.NONE,
                                 TestServices.answeredBy(StubbedProvider.failing(
                                         "the person answers, not the model")).completions());
    }
}
