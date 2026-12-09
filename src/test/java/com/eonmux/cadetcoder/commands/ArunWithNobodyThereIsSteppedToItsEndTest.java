package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.ActionBlockParser;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.util.ExitCode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A command stepped with nobody to answer it ({@link UnattendedRun}), what an agent run carries on
 * from ({@link AgentResumption}), and the action a classic agent's reply names
 * ({@link AgentActions}).
 */
class ArunWithNobodyThereIsSteppedToItsEndTest {

    /** Reads an action block in a reply, as the classic loop does. */
    private static final ActionBlockParser BLOCKS = new ActionBlockParser(ManualTicker.standing());

    private TestOutputCapture output;

    @BeforeEach
    void captureOutput() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void releaseOutput() {
        output.stopCapture();
    }

    /** A command that answers each step with the next of the results it was given. */
    private static IterativeCommand stepping(IterativeCommand.StepResult... results) {
        Deque<IterativeCommand.StepResult> left = new ArrayDeque<>(List.of(results));
        return new IterativeCommand() {
            @Override
            public StepResult executeStep(String[] args, Map<String, Object> context, String reply) {
                return left.isEmpty() ? StepResult.success("done", context) : left.pop();
            }

            @Override
            public String getInitialPrompt(String[] args) {
                return null;
            }

            @Override
            public int execute(String[] args) {
                return 0;
            }

            @Override
            public String getUsage() {
                return "stepping";
            }
        };
    }

    @Test
    void aStepThatCompletesEndsTheRunWithItsOutcome() {
        // Arrange
        Map<String, Object> context = new HashMap<>();
        IterativeCommand    command = stepping(
                IterativeCommand.StepResult.continuing("File not found: a.txt", context, "next?"),
                IterativeCommand.StepResult.success("all done", context));

        // Act
        int exit = new UnattendedRun(command, context).run(new String[0], 10);

        // Assert
        assertThat(exit).isEqualTo(ExitCode.OK);
        assertThat(output.getAllOutput()).contains("File not found: a.txt").contains("all done");
    }

    @Test
    void aFailureOrAnInterruptionEndsTheRunWhetherOrNotItSaysSo() {
        Map<String, Object> context = new HashMap<>();

        assertThat(new UnattendedRun(stepping(IterativeCommand.StepResult.failure("broke", context)),
                                     context).run(null, 10)).isEqualTo(ExitCode.FAILED);
        assertThat(new UnattendedRun(stepping(IterativeCommand.StepResult.failure("", context)),
                                     context).run(null, 10)).isEqualTo(ExitCode.FAILED);
        assertThat(new UnattendedRun(stepping(IterativeCommand.StepResult.interrupted("", context)),
                                     context).run(null, 10)).isEqualTo(ExitCode.INTERRUPTED);
        assertThat(new UnattendedRun(stepping(
                IterativeCommand.StepResult.interrupted("taken back", context)), context)
                           .run(null, 10)).isEqualTo(ExitCode.INTERRUPTED);
        assertThat(output.getAllOutput()).contains("broke").contains("taken back");
    }

    @Test
    void aStepThatSaysTheSameThingOverAndOverStopsTheRun() {
        // Arrange
        Map<String, Object>           context = new HashMap<>();
        IterativeCommand.StepResult[] same    = new IterativeCommand.StepResult[20];
        for (int i = 0; i < same.length; i++) {
            same[i] = IterativeCommand.StepResult.continuing("still waiting", context, "again?");
        }

        // Act
        int exit = new UnattendedRun(stepping(same), context).run(new String[0], 20);

        // Assert
        assertThat(exit).isEqualTo(1);
    }

    @Test
    void aRunOutOfIterationsSaysWhichLimitItReached() {
        // Arrange
        Map<String, Object> context = new HashMap<>();
        IterativeCommand    command = stepping(
                IterativeCommand.StepResult.continuing("", context, "next?"),
                IterativeCommand.StepResult.continuing("", context, "next?"));

        // Act
        int exit = new UnattendedRun(command, context).run(new String[0], 2);

        // Assert
        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("configured limit of 2 iterations");
    }

    @Test
    void aNewRunCarriesNothingOn() {
        // Arrange
        Map<String, Object> context = new HashMap<>();

        // Act
        AgentResumption.NONE.carryInto(context);
        ResumePoint.Agent progress = AgentResumption.NONE.progress(context);

        // Assert
        assertThat(AgentResumption.NONE.isResume()).isFalse();
        assertThat(context).doesNotContainKey("uberChecksPassed");
        assertThat(progress.didSomething()).isFalse();
        assertThat(new AgentResumption(null, null).note()).isEmpty();
    }

    @Test
    void aResumedRunCarriesOnWhereTheLastOneStood() {
        // Arrange
        ResumePoint.Agent stopped    = new ResumePoint.Agent(null, List.of("read a"), null, 2);
        AgentResumption   resumption = AgentResumption.of(stopped, "");
        Map<String, Object> context  = new HashMap<>();

        // Act
        resumption.carryInto(context);
        context.put(AgentHarnessStep.RUN_RECORD, "/runs/7");
        ResumePoint.Agent progress = resumption.progress(context);

        // Assert
        assertThat(resumption.isResume()).isTrue();
        assertThat(resumption.note()).contains("The user interrupted an earlier run");
        assertThat(context).containsEntry("uberChecksPassed", 2);
        assertThat(progress.record()).isEqualTo("/runs/7");
        assertThat(progress.uberChecksPassed()).isEqualTo(2);
        assertThat(progress.earlier()).contains("read a");
    }

    @Test
    void aCommandLineOfOnlyUnicodeSpaceNamesNoCommand() {
        // Arrange: trim() keeps U+2003, which the tokenizer counts as a space.
        String reply = "COMMAND:  \ncomplete the summary";

        // Act
        AgentAction action = AgentActions.from(reply, BLOCKS);

        // Assert
        assertThat(action).isNull();
    }

    @Test
    void aReplyThatOpensWithCompleteIsACompletion() {
        // Act
        AgentAction bare  = AgentActions.from("complete all tests pass", BLOCKS);
        AgentAction alone = AgentActions.from("  Complete  ", BLOCKS);

        // Assert
        assertThat(bare.command()).isEqualTo("complete");
        assertThat(bare.args()).containsExactly("all", "tests", "pass");
        assertThat(alone.args()).isEmpty();
        assertThat(AgentActions.from("Sure, I will help", BLOCKS)).isNull();
        assertThat(AgentActions.from(null, BLOCKS)).isNull();
    }
}
