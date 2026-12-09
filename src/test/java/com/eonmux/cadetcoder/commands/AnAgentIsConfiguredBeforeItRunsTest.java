package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.harness.budget.BudgetLimits;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The steps an agent run takes before it runs; see {@link AgentSteps}. */
class AnAgentIsConfiguredBeforeItRunsTest {

    private final TestServices services = TestServices.create();

    private static Map<String, Object> at(String step) {
        Map<String, Object> context = new HashMap<>();
        context.put("step", step);
        return context;
    }

    @Test
    void aTaskAskedForAndNotGivenCancelsTheRun() {
        // Act
        IterativeCommand.StepResult result =
                agent().executeStep(new String[0], at("get_task"), "   ");

        // Assert
        assertThat(result.isComplete()).isTrue();
        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).isEqualTo("No task provided, agent cancelled");
    }

    @Test
    void aTaskGivenInReplyIsRunWithNoBudgetAndConfirmedFirst() {
        // Arrange
        Map<String, Object> context = at("get_task");

        // Act
        IterativeCommand.StepResult result =
                agent().executeStep(new String[0], context, "  tidy the imports ");

        // Assert
        assertThat(context).containsEntry("task", "tidy the imports")
                           .containsEntry("maxStepCount", AgentOptions.UNLIMITED)
                           .containsEntry("timeoutSec", AgentOptions.UNLIMITED)
                           .containsEntry("classic", false)
                           .containsEntry("budget", BudgetLimits.unlimited())
                           .containsEntry("step", "confirm_execution");
        assertThat(result.isComplete()).isFalse();
        assertThat(result.getNextPrompt()).contains("tidy the imports")
                                          .contains("as many steps as needed")
                                          .contains("Do you want to proceed? (yes/no)");
    }

    @Test
    void aRunNobodyAuthorisedIsTakenBackRatherThanFailed() {
        // Arrange
        Map<String, Object> context = at("confirm_execution");
        context.put("task", "tidy the imports");
        context.put("maxStepCount", AgentOptions.UNLIMITED);

        // Act
        IterativeCommand.StepResult result =
                agent().executeStep(new String[0], context, "no");

        // Assert
        assertThat(result.isInterrupted()).isTrue();
        assertThat(result.isError()).isFalse();
        assertThat(result.getOutput()).isEqualTo("Agent execution cancelled");
    }

    @Test
    void aFailedStepIsNotRetriedUnlessThePersonSaysSo() {
        // Act
        IterativeCommand.StepResult result =
                agent().executeStep(new String[0], at("handle_error"), "no thanks");

        // Assert
        assertThat(result.isError()).isTrue();
        assertThat(result.getOutput()).isEqualTo("Agent execution stopped due to error");
    }

    @Test
    void aStepNobodyKnowsEndsTheRunSayingWhichItWas() {
        // Act
        IterativeCommand.StepResult result =
                agent().executeStep(new String[0], at("somewhere_else"), null);

        // Assert
        assertThat(result.isComplete()).isTrue();
        assertThat(result.isError()).isFalse();
        assertThat(result.getOutput()).isEqualTo("Unknown step: somewhere_else");
    }

    @Test
    void anInvocationWithNoTaskAsksForOne() {
        // Arrange
        Map<String, Object> context = at("initial");

        // Act
        IterativeCommand.StepResult result =
                agent().executeStep(new String[] {"-v"}, context, null);

        // Assert
        assertThat(context).containsEntry("step", "get_task");
        assertThat(result.getNextPrompt())
                .isEqualTo("What task would you like the AI agent to complete?");
    }

    private AgentCommand agent() {
        return services.agent();
    }
}
