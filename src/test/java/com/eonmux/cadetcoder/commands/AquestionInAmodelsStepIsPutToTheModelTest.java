package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.OutputCapture;
import com.eonmux.cadetcoder.ui.OutputRouter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * In auto mode, a command's question during a model's step is answered by the model, separately.
 *
 * <h2>The defect</h2>
 *
 * <p>{@code multiedit} asked the user to confirm its edits from inside a model's step, where nobody
 * sees the question. The log then said "No one to ask: declining confirmation (safe default)", "No
 * one can be asked from a worker; using default input 'no'" and "Applying without confirmation", in
 * that order, and applied the edit. With {@code security.commandApproval} at {@code auto} the model
 * answers such a question in a request of its own, as it already does for shell commands, and the
 * edit is applied or not by that answer.</p>
 *
 * <h2>Why a malformed edit block is refused and not guessed at</h2>
 *
 * <p>An edit whose EDIT_START block did not parse was handed to a second model call to work out
 * what was meant. That call was not given the file name, answered "The user wants to apply changes
 * to a file, but hasn't specified which file", and its reply -- token counts first -- became the
 * error the model read. The command now says what is wrong with the block.</p>
 */
class AquestionInAmodelsStepIsPutToTheModelTest {

    @TempDir
    Path folder;

    private String originalWorkingDir;

    private TestOutputCapture output;
    /** The model questions are put to: one that declines, unless a test says otherwise. */
    private StubbedProvider   model;
    private Path              file;
    /** The services the command under test was last built over. */
    private TestServices      services;

    @BeforeEach
    void setUp() throws Exception {
        // The folder is the project, as it is when a user works on their own code.
        originalWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", folder.toAbsolutePath().toString());
        model = StubbedProvider.answering("ANSWER: no\nBECAUSE: nothing here was meant to ask.");
        file  = folder.resolve("guide.md");
        Files.writeString(file, "# Guide\n\nvalue = 30\n");
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        System.setProperty("user.dir", originalWorkingDir);
        output.stopCapture();
        System.clearProperty(CommandApproval.PROPERTY);
    }

    /** Has the model answer every question a command puts to it with {@code reply}. */
    private void theModelAnswers(String reply) {
        model = StubbedProvider.answering(reply);
    }

    /** A new {@code multiedit}, wired as the program wires it, asking {@link #model}. */
    private MultiEditCommand multiEdit() {
        return servicesThatReadTheFile().command(MultiEditCommand.class);
    }

    /** A new {@code write}, wired as the program wires it, asking {@link #model}. */
    private WriteCommand write() {
        return servicesThatReadTheFile().command(WriteCommand.class);
    }

    /**
     * New services asking {@link #model}, whose session has read {@link #file}.
     *
     * <p>A file the model never read is refused before anyone is asked about the change, and the
     * question is the subject here.</p>
     */
    private TestServices servicesThatReadTheFile() {
        services = TestServices.answeredBy(model);
        services.reads().sawContents(file);
        return services;
    }

    /**
     * The session's conversation, which the model's answer for the person stays out of: it is an
     * answer to a command's question, not a turn of the conversation.
     */
    private List<String> conversation() {
        return services.session().getConversationHistory();
    }

    private int editByTheModel() {
        return ModelDispatch.run("multiedit", () -> multiEdit().execute(new String[] {
                file.toString(),
                "EDIT_START\nOLD: value = 30\nNEW: value = 45\nREPLACE_ALL: false\nEDIT_END"}));
    }

    @Test
    void inAutoModeTheEditIsAppliedWhenTheModelAgrees() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        theModelAnswers("ANSWER: yes\nBECAUSE: the preview changes one value as asked.");

        assertThat(editByTheModel()).isZero();

        assertThat(Files.readString(file)).contains("value = 45");
        assertThat(output.getAllOutput())
                .contains("Answered by the model")
                .doesNotContain("Applying without confirmation")
                .doesNotContain("declining confirmation");
        assertThat(model.asked()).hasSize(1);
        assertThat(conversation()).isEmpty();
    }

    @Test
    void themodelIsShownTheWholeChangeItIsAskedToApprove() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        String longLine = "value = 30 // " + "a comment that runs well past fifty characters ".repeat(3);
        Files.writeString(file, "# Guide\n\n" + longLine + "\n");
        theModelAnswers("ANSWER: yes\nBECAUSE: the change is shown whole.");

        int exit = ModelDispatch.run("multiedit", () -> multiEdit().execute(new String[] {
                file.toString(),
                "EDIT_START\nOLD: " + longLine + "\nNEW: value = 45\nREPLACE_ALL: false\nEDIT_END"}));

        assertThat(exit).isZero();
        assertThat(model.asked()).hasSize(1);
        assertThat(model.lastUserPrompt())
                .contains("-" + longLine)
                .contains("+value = 45")
                .doesNotContain("...");
        assertThat(conversation()).isEmpty();
    }

    @Test
    void inAutoModeTheEditIsNotAppliedWhenTheModelRefuses() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        theModelAnswers("ANSWER: no\nBECAUSE: the change is not what was asked for.");

        assertThat(editByTheModel()).isNotZero();

        assertThat(Files.readString(file)).contains("value = 30");
        assertThat(output.getAllOutput())
                .contains("the change is not what was asked for")
                .doesNotContain("Applying without confirmation");
    }

    /** A router whose person answers {@code yes}. */
    private static OutputRouter aPersonWhoSays(boolean yes) {
        OutputRouter router = mock(OutputRouter.class);
        when(router.canPrompt()).thenReturn(true);
        when(router.getConfirmation(anyString())).thenReturn(yes);
        return router;
    }

    private int editByTheModelWith(OutputRouter router) {
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);
            return editByTheModel();
        }
    }

    @Test
    void inAutoModeAnEditTheModelRefusesIsPutToThePerson() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        theModelAnswers("ANSWER: no\nBECAUSE: the change is not what was asked for.");
        OutputRouter router = aPersonWhoSays(true);

        assertThat(editByTheModelWith(router)).isZero();

        verify(router).getConfirmation(anyString());
        assertThat(Files.readString(file)).contains("value = 45");
        assertThat(output.getAllOutput())
                .contains("The model, answering for you, said no: the change is not what was asked for")
                .contains("Answered by the user: yes");
    }

    @Test
    void thePersonsNoStands() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        theModelAnswers("ANSWER: no\nBECAUSE: the change is not what was asked for.");

        assertThat(editByTheModelWith(aPersonWhoSays(false))).isNotZero();

        assertThat(Files.readString(file)).contains("value = 30");
        assertThat(output.getAllOutput()).contains("Answered by the user: no");
    }

    @Test
    void anEditTheModelAllowsIsNotPutToThePerson() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        theModelAnswers("ANSWER: yes\nBECAUSE: the preview changes one value as asked.");
        OutputRouter router = aPersonWhoSays(false);

        assertThat(editByTheModelWith(router)).isZero();

        verify(router, never()).getConfirmation(anyString());
        assertThat(Files.readString(file)).contains("value = 45");
    }

    @Test
    void anAnswerThatCannotBeReadDeclines() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        theModelAnswers("Sure, looks fine to me!");

        assertThat(editByTheModel()).isNotZero();

        assertThat(Files.readString(file)).contains("value = 30");
    }

    @Test
    void inManualModeTheModelIsNotAsked() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "manual");

        editByTheModel();

        assertThat(model.asked()).isEmpty();
    }

    @Test
    void inAutoModeAnOverwriteIsPutToTheModelWithWhatItReplaces() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        theModelAnswers("ANSWER: yes\nBECAUSE: the file was read and is being rewritten.");
        int[] exit = new int[1];

        List<String> transcript = OutputCapture.collect(() -> exit[0] = ModelDispatch.run(
                "write", () -> write().execute(new String[] {file.toString(), "new text"})));

        assertThat(exit[0]).isZero();
        assertThat(Files.readString(file)).isEqualTo("new text");
        assertThat(transcript).anySatisfy(line -> assertThat(line).contains("Answered by the model"));
        assertThat(model.asked()).hasSize(1);
        assertThat(model.lastUserPrompt()).contains(file.toString());
        assertThat(conversation()).isEmpty();
    }

    @Test
    void inManualModeAnOverwriteNobodyCanSeeIsDeclined() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "manual");
        int[] exit = new int[1];

        OutputCapture.collect(() -> exit[0] = ModelDispatch.run(
                "write", () -> write().execute(new String[] {file.toString(), "new text"})));

        assertThat(exit[0]).isNotZero();
        assertThat(Files.readString(file)).contains("value = 30");
        assertThat(model.asked()).isEmpty();
    }

    @Test
    void anEditThatCannotApplyIsRefusedBeforeTheModelIsAsked() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");

        int exit = ModelDispatch.run("multiedit", () -> multiEdit().execute(new String[] {
                file.toString(),
                "EDIT_START\nOLD: value = 31\nNEW: value = 45\nREPLACE_ALL: false\nEDIT_END"}));

        assertThat(exit).isNotZero();
        assertThat(model.asked()).isEmpty();
        assertThat(output.getAllOutput()).contains("No edits were applied");
    }

    @Test
    void amalformedEditBlockIsRefusedWithWhatIsWrongWithIt() throws Exception {
        int exit = ModelDispatch.run("multiedit", () -> multiEdit().execute(
                new String[] {file.toString(), "EDIT_START", "OLD:", "value", "=", "30", "NEW:",
                              "value", "=", "45", "EDIT_END"}));

        assertThat(exit).isNotZero();
        assertThat(model.asked()).isEmpty();
        assertThat(output.getAllOutput()).contains("own line").contains("ARGS_BEGIN");
        assertThat(Files.readString(file)).contains("value = 30");
    }
}
