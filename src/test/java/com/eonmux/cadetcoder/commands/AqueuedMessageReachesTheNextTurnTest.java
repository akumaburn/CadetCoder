package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.ActionBlockParser;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mockito;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A message sent while a conversation runs reaches the model at its next request.
 *
 * <p><b>What is locked here</b>: that the chat loop puts the message in its transcript after the
 * step that was running when it arrived, as the person's words; that the agent's classic loop
 * takes it through the handle the executor passes in the step context, though it runs its whole
 * loop inside one step; and that its history keeps the message in its place among the actions.</p>
 */
public class AqueuedMessageReachesTheNextTurnTest {

    /** Reads an action block in a reply, as the classic loop does. */
    private static final ActionBlockParser BLOCKS = new ActionBlockParser(ManualTicker.standing());

    private static final String LIST_FILES = "ACTION_START\nCOMMAND: ls\nARGS: .\n"
                                             + "REASON: see what is there\nACTION_END";

    /**
     * A message no source file contains, built when the test runs. The agent's prompt carries
     * snippets of the project, this test among them, so a literal would be found there.
     */
    private static final String NOTE = String.join("-", "keep", "every", "edit", "small");

    private TestOutputCapture output;
    private TestServices      services;
    private QueuedMessages    queued;

    @Before
    public void setUp() {
        System.setProperty("cadet.interactive", "false");
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        System.clearProperty("cadet.interactive");
    }

    /**
     * Builds the services over {@code model}, with this thread as the one whose run takes the
     * messages, as the shell's own thread is.
     */
    private void runAnsweredBy(StubbedProvider model) {
        services = TestServices.answeredBy(model);
        queued   = services.services().queued();
        queued.ownedBy(Thread.currentThread());
    }

    private static QueuedMessages.Line message(String text) {
        return new QueuedMessages.Line(text, text, text, text);
    }

    private static List<String> userPrompts(StubbedProvider provider) {
        return provider.asked().stream().map(PromptData::getUserPrompt).toList();
    }

    @Test
    public void theChatLoopAddsTheMessageAfterTheStepItArrivedDuring() {
        String[]         args    = {"look"};
        IterativeCommand command = Mockito.mock(IterativeCommand.class);
        Mockito.when(command.supportsIterativeExecution(args)).thenReturn(true);
        Mockito.when(command.getInitialPrompt(args)).thenReturn("Look at the widget");
        Mockito.when(command.executeStep(Mockito.any(), Mockito.anyMap(), Mockito.anyString()))
               .thenAnswer(call -> {
                   // Sent while the step runs, as a person typing during a command would.
                   queued.add(message("also check the docs"));
                   return IterativeCommand.StepResult.continuing("the widget is blue",
                                                          new HashMap<>(), "What next?");
               })
               .thenReturn(IterativeCommand.StepResult.success("done", new HashMap<>()));

        StubbedProvider provider = StubbedProvider.answering("Looked at it.", "Done.");
        runAnsweredBy(provider);
        new IterativeExecutor(services.conversation()).execute(command, args);

        List<String> prompts = userPrompts(provider);
        assertThat(prompts).hasSize(2);
        assertThat(prompts.get(0)).doesNotContain("also check the docs");
        String second = prompts.get(1);
        assertThat(second).contains("User: also check the docs");
        assertThat(second.indexOf("User: also check the docs"))
                .as("after the step that was running when it was sent")
                .isGreaterThan(second.indexOf("Next prompt: What next?"));
        assertThat(queued.size()).isZero();
        assertThat(output.getAllOutput())
                .contains("Added to the conversation: also check the docs");
    }

    /** The request that carried it was refused, so the model never read it; the shell says so. */
    @Test
    public void aMessageTheModelNeverReadIsReportedWhenTheRunEnds() {
        String[]         args    = {"look"};
        IterativeCommand command = Mockito.mock(IterativeCommand.class);
        Mockito.when(command.supportsIterativeExecution(args)).thenReturn(true);
        Mockito.when(command.getInitialPrompt(args)).thenReturn("Look at the widget");
        Mockito.when(command.executeStep(Mockito.any(), Mockito.anyMap(), Mockito.anyString()))
               .thenAnswer(call -> {
                   queued.add(message("also check the docs"));
                   return IterativeCommand.StepResult.continuing("the widget is blue",
                                                          new HashMap<>(), "What next?");
               });

        runAnsweredBy(StubbedProvider.refusingAt(2, "Looked at it."));
        new IterativeExecutor(services.conversation()).execute(command, args);

        assertThat(queued.size()).isZero();
        assertThat(output.getAllOutput())
                .contains("The run ended before the model read: also check the docs");
    }

    @Test
    public void theAgentsClassicLoopTakesTheMessageThroughTheStepContext() {
        StubbedProvider provider = StubbedProvider.answering(LIST_FILES, "TASK COMPLETE: done");
        runAnsweredBy(provider);
        queued.add(message(NOTE));

        new IterativeExecutor(services.conversation()).execute(services.command(AgentCommand.class),
                                        new String[] {"--classic", "-y", "tidy the notes"});

        assertThat(userPrompts(provider)).isNotEmpty();
        assertThat(userPrompts(provider).get(0)).contains("- The user said: " + NOTE);
        assertThat(queued.size()).isZero();
    }

    @Test
    public void theAgentsHistoryKeepsAMessageInItsPlaceAmongTheActions() throws Exception {
        AgentState state = new AgentState("tidy the notes", 0, ManualTicker.standing());
        state.addExecutedAction(AgentActions.from(LIST_FILES, BLOCKS), 0, "notes.md");
        state.addMessage("only touch the notes");
        state.addExecutedAction(AgentActions.from(LIST_FILES, BLOCKS), 0, "notes.md");
        Map<String, Object> context = new HashMap<>();
        TestServices        around  = TestServices.create();

        String prompt = AgentPrompts.user(state, context, new AgentPrompts.Surroundings(
                Mockito.mock(com.eonmux.cadetcoder.context.ContextEngine.class),
                around.harness().project().repository(), around.background().notices()));

        int message = prompt.indexOf("The user said: only touch the notes");
        assertThat(message).isGreaterThan(prompt.indexOf("- ls"));
        assertThat(prompt.indexOf("- ls", message)).as("the second action follows it")
                                                   .isGreaterThan(message);
    }

    /** A resumed classic run is told what the person said, where they said it. */
    @Test
    public void aResumedClassicRunKeepsTheMessagesInTheirPlace() {
        AgentState state = new AgentState("tidy the notes", 0, ManualTicker.standing());
        state.addExecutedAction(AgentActions.from(LIST_FILES, BLOCKS), 0, "notes.md");
        state.addMessage("only touch the notes");
        state.addExecutedAction(AgentActions.from(LIST_FILES, BLOCKS), 0, "notes.md");

        List<String> kept = AgentResumeNote.actionsOf(state);

        assertThat(kept).hasSize(3);
        assertThat(kept.get(0)).startsWith("ls");
        assertThat(kept.get(1)).isEqualTo("The user said: only touch the notes");
        assertThat(kept.get(2)).startsWith("ls");
    }
}
