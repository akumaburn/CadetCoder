package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.SessionState;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.*;

import java.io.*;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class PlanModeCommandTest {

    private final ByteArrayOutputStream        outputStream = new ByteArrayOutputStream();
    private final PrintStream                  originalOut  = System.out;
    private final InputStream                  originalIn   = System.in;
    private final PlanDraft                    draft        = new PlanDraft();
    private final CommandRegistry              registry     = TestServices.create().registry();
    private final SessionStore                 mockSessionManager = mock(SessionStore.class);
    private       PlanModeCommand              command;
    private       SessionState                 mockSessionState;

    @Before
    public void setUp() throws Exception {
        command = new PlanModeCommand(draft, registry, () -> mockSessionManager);
        System.setOut(new PrintStream(outputStream));
        // Set a default empty input stream to prevent hanging
        System.setIn(new ByteArrayInputStream(new byte[0]));

        mockSessionState = mock(SessionState.class);
        when(mockSessionManager.getSessionState()).thenReturn(mockSessionState);
    }

    /**
     * The plan as the session was given it.
     *
     * <p>Where a finished plan ends up. It used to be asserted on the static buffer, which is
     * where a plan sat when nothing had been done with it: "done" turned plan mode off without
     * going through the exit, so the buffer kept the text and nothing could reach it -- not
     * {@code plan --exit}, which refuses once plan mode is off, and not the next {@code plan},
     * which empties it. Asserting on the buffer was asserting that the work had been kept
     * somewhere useless.</p>
     */
    private String whatTheSessionWasGiven() {
        org.mockito.ArgumentCaptor<String> recorded =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(mockSessionManager).addUserRequest(recorded.capture());
        return recorded.getValue();
    }

    @After
    public void tearDown() throws Exception {
        System.setOut(originalOut);
        System.setIn(originalIn);
    }

    @Test
    public void testEnterPlanModeWithInitialPlan() {
        // Arrange - Set input stream to exit immediately
        command.setInputStream(new ByteArrayInputStream("done\n".getBytes()));

        // Act
        int result = command.execute(new String[] {"Initial", "plan", "description"});

        // Assert
        assertEquals(0, result);
        assertFalse(draft.isCollecting()); // Should exit after "done"
        assertEquals("Plan for this session:\nInitial plan description\n", whatTheSessionWasGiven());
        assertEquals("", draft.text());

        String output = outputStream.toString();
        assertTrue(output.contains("Entering Plan Mode"));
        assertTrue(output.contains("Initial plan recorded"));
    }

    @Test
    public void testEnterPlanModeInteractive() {
        // Arrange
        String userInput = "Step 1: Do this\nStep 2: Do that\ndone\n";
        command.setInputStream(new ByteArrayInputStream(userInput.getBytes()));

        // Act
        int result = command.execute(new String[0]);

        // Assert
        assertEquals(0, result);
        assertFalse(draft.isCollecting()); // Exited after 'done'
        String plan = whatTheSessionWasGiven();
        assertTrue(plan.contains("Step 1: Do this"));
        assertTrue(plan.contains("Step 2: Do that"));

        String output = outputStream.toString();
        // Plan Summary might not be shown if plan mode exits before summary
        assertTrue(output.contains("Entering Plan Mode") || output.contains("Plan Summary"));
    }

    @Test
    public void testExitPlanMode() throws Exception {
        // Arrange - Enter plan mode first
        draft.begin("Test plan content");

        // Simulate user saying 'no' to execution
        command.setInputStream(new ByteArrayInputStream("n\n".getBytes()));

        // Act
        int result = command.execute(new String[] {"-e"});

        // Assert
        assertEquals(0, result);
        assertFalse(draft.isCollecting());
        // Recorded in the conversation, which is the part of a session that is restored AND
        // handed back to the model. It used to go to SessionState.currentCommand, which nothing
        // reads, so "the plan is saved" was true of the file and false of every use of it.
        verify(mockSessionManager).addUserRequest("Plan for this session:\nTest plan content\n");
        verify(mockSessionManager).saveSession();

        String output = outputStream.toString();
        assertTrue(output.contains("Exiting Plan Mode"));
        assertTrue(output.contains("Your plan has been recorded"));
        assertTrue(output.contains("Plan saved for future execution"));
    }

    @Test
    public void testExitPlanModeWithExecution() throws Exception {
        // Arrange - Enter plan mode first
        draft.begin("Execute this plan");

        // Simulate user saying 'yes' to execution
        command.setInputStream(new ByteArrayInputStream("y\n".getBytes()));

        // Act - expect this to fail due to agent command not found, but should still return 0
        int result = command.execute(new String[] {"--exit"});

        // Assert
        assertEquals(0, result);
        assertFalse(draft.isCollecting());

        String output = outputStream.toString();
        assertTrue(output.contains("Would you like to execute this plan now?"));
        assertTrue(output.contains("Executing plan with AI agent..."));
    }

    @Test
    public void testExitPlanModeNotInPlanMode() {
        // Act
        int result = command.execute(new String[] {"-e"});

        // Assert
        assertEquals(0, result);
        String output = outputStream.toString();
        assertTrue(output.contains("Not currently in plan mode"));
    }

    @Test
    public void testExitPlanModeEmptyPlan() throws Exception {
        // Arrange - Enter plan mode but don't add content
        draft.begin();

        // Act
        int result = command.execute(new String[] {"-e"});

        // Assert
        assertEquals(0, result);
        assertFalse(draft.isCollecting());

        String output = outputStream.toString();
        assertTrue(output.contains("Exited plan mode with no plan"));
    }

    @Test
    public void testAlreadyInPlanMode() throws Exception {
        // Arrange - Already in plan mode
        draft.begin();

        // Act
        int result = command.execute(new String[] {"test"});

        // Assert
        assertEquals(0, result);
        String output = outputStream.toString();
        assertTrue(output.contains("Already in plan mode"));
    }

    @Test
    public void testInteractiveExitCommand() {
        // Arrange
        String userInput = "Some plan\nexit\n";
        command.setInputStream(new ByteArrayInputStream(userInput.getBytes()));

        // Act
        int result = command.execute(new String[0]);

        // Assert
        assertEquals(0, result);
        assertFalse(draft.isCollecting());
        assertTrue(whatTheSessionWasGiven().contains("Some plan"));
    }

    @Test
    public void testInteractivePlanExitCommand() throws Exception {
        // Arrange - Enter plan mode first
        draft.begin();

        String userInput = "plan --exit\nn\n";
        command.setInputStream(new ByteArrayInputStream(userInput.getBytes()));

        // Act
        int result = command.execute(new String[0]);

        // Assert
        assertEquals(0, result);
        assertTrue(draft.isCollecting()); // Should still be in plan mode since we entered interactive mode
    }

    @Test
    public void testExceptionHandling() throws Exception {
        // Arrange -- the recording step is what can fail now that the plan goes into the
        // conversation rather than into a field nothing reads.
        doThrow(new RuntimeException("Test error"))
                .when(mockSessionManager).addUserRequest(anyString());

        draft.begin("Test plan");

        command.setInputStream(new ByteArrayInputStream("n\n".getBytes()));

        // Act: the failure reaches the registry that dispatched the command, which reports it
        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> command.execute(new String[] {"-e"}));

        // Assert
        assertEquals("Test error", thrown.getMessage());
        String output = outputStream.toString();
        // The exception happens after "Your plan has been recorded"
        assertTrue("Expected normal exit output: " + output, output.contains("Your plan has been recorded"));
    }

    @Test
    public void testCallMethodEnterMode() throws Exception {
        // Arrange
        PlanModeCommand cmdWithParams  = new PlanModeCommand(draft, registry, () -> mockSessionManager);
        var             planPartsField = PlanModeCommand.class.getDeclaredField("planParts");
        planPartsField.setAccessible(true);
        planPartsField.set(cmdWithParams, new String[] {"Test", "plan"});

        var exitField = PlanModeCommand.class.getDeclaredField("exitPlanMode");
        exitField.setAccessible(true);
        exitField.set(cmdWithParams, false);

        // Provide simulated input for the interactive mode
        String                       simulatedInput = "done\n"; // Exit immediately
        java.io.ByteArrayInputStream inputStream    = new java.io.ByteArrayInputStream(simulatedInput.getBytes());
        cmdWithParams.setInputStream(inputStream);

        // Act
        Integer result = cmdWithParams.call();

        // Assert
        assertEquals(0, (int) result);
        assertTrue(whatTheSessionWasGiven().contains("Test plan"));
    }

    @Test
    public void testCallMethodExitMode() throws Exception {
        // Arrange - Enter plan mode first
        draft.begin("Test plan");

        PlanModeCommand cmdWithParams = new PlanModeCommand(draft, registry, () -> mockSessionManager);
        var             exitField     = PlanModeCommand.class.getDeclaredField("exitPlanMode");
        exitField.setAccessible(true);
        exitField.set(cmdWithParams, true);

        cmdWithParams.setInputStream(new ByteArrayInputStream("n\n".getBytes()));

        // Act
        Integer result = cmdWithParams.call();

        // Assert
        assertEquals(0, (int) result);
        assertFalse(draft.isCollecting());
    }

    @Test
    public void testGetDescription() {
        assertEquals("Plan a change before any of it is made", command.getDescription());
    }

    @Test
    public void testGetUsage() {
        assertEquals("plan [initial_description]\n"
                     + "plan -e|--exit              leave plan mode and act on the plan",
                     command.getUsage());
    }

    /**
     * planmode-4: with no "done"/"exit" terminator and only blank input, the interactive plan
     * loop must terminate (treat empty/blank as EOF) rather than spin forever appending blanks.
     * The test asserts completion via a timeout so a regression would fail (hang) instead of pass.
     */
    @Test(timeout = 5000)
    public void testInteractiveLoopTerminatesOnBlankInput() {
        // Only a single blank line, then end-of-stream: no explicit "done"/"exit".
        command.setInputStream(new ByteArrayInputStream("\n".getBytes()));

        int result = command.execute(new String[0]);

        assertEquals(0, result);
        assertFalse("Blank/EOF input must end plan mode, not spin", draft.isCollecting());
    }

    /**
     * planmode-4: a completely empty stream (immediate EOF) must also end the loop cleanly.
     */
    @Test(timeout = 5000)
    public void testInteractiveLoopTerminatesOnEmptyStream() {
        command.setInputStream(new ByteArrayInputStream(new byte[0]));

        int result = command.execute(new String[0]);

        assertEquals(0, result);
        assertFalse(draft.isCollecting());
    }

    /**
     * planmode-4: a blank line that follows real content must terminate input without recording
     * the blank as plan content, while preserving the content captured before it.
     *
     * <p>No {@code timeout} on this one, unlike the two above it. JUnit runs a timed test on a
     * thread of its own and a Mockito static mock only applies to the thread that made it, so a
     * timed test here would reach the real {@link SessionStore} and write a session file on the
     * machine running the suite. The two tests above cover the hang this attribute was guarding
     * against -- neither of them has a plan to record, so neither reaches the session at all.</p>
     */
    @Test
    public void testBlankLineDoesNotRecordEmptyContent() {
        command.setInputStream(new ByteArrayInputStream("Real step\n\n".getBytes()));

        int result = command.execute(new String[0]);

        assertEquals(0, result);
        String plan = whatTheSessionWasGiven();
        assertTrue(plan.contains("Real step"));
        // The trailing blank line must not be appended as its own empty plan entry.
        assertFalse(plan.contains("\n\n"));
    }

    /**
     * planmode-5: on plan exit with execution confirmed, the command dispatches the agent through
     * the registry it was given.
     */
    @Test
    public void testReusesInjectedRegistryForAgentExecution() throws Exception {
        draft.begin("Injected plan");

        CommandRegistry mockRegistry = mock(CommandRegistry.class);
        when(mockRegistry.executeCommand(eq("agent"), any(String[].class))).thenReturn(0);
        command = new PlanModeCommand(draft, mockRegistry, () -> mockSessionManager);

        command.setInputStream(new ByteArrayInputStream("y\n".getBytes()));

        int result = command.execute(new String[] {"--exit"});

        assertEquals(0, result);
        verify(mockRegistry).executeCommand(eq("agent"), eq(new String[] {"Injected plan\n"}));
    }

    /**
     * planmode-5: declining execution must not attempt any agent dispatch (and must still
     * complete cleanly).
     */
    @Test
    public void testNoAgentDispatchWhenExecutionDeclined() throws Exception {
        draft.begin("Declined plan");

        CommandRegistry mockRegistry = mock(CommandRegistry.class);
        command = new PlanModeCommand(draft, mockRegistry, () -> mockSessionManager);

        command.setInputStream(new ByteArrayInputStream("n\n".getBytes()));

        int result = command.execute(new String[] {"--exit"});

        assertEquals(0, result);
        verify(mockRegistry, never()).executeCommand(anyString(), any(String[].class));
    }
}