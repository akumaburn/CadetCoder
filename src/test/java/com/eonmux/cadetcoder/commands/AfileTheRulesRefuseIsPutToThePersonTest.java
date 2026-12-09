package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.security.FileGrants;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.security.WritePathPolicy;
import com.eonmux.cadetcoder.test.SandboxedShell;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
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
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A file the file rules refuse is put to the person at the terminal before the action is refused.
 *
 * <h2>The defect</h2>
 *
 * <p>A model's {@code read} of a file outside the project, a credential file or a system file was
 * refused before anybody was asked, while the person who could have allowed it sat watching. The
 * person is asked now, with the rule that holds the file, and a yes lets that one action open that
 * one file. The model is never the one asked, and a refusal stands only where nobody can be asked
 * or where sandbox mode would refuse the file anyway.</p>
 */
class AfileTheRulesRefuseIsPutToThePersonTest {

    @TempDir
    Path project;

    @TempDir
    Path elsewhere;

    private String            originalWorkingDir;
    private OutputRouter      router;
    private TestOutputCapture output;
    private TestServices      services;

    @BeforeEach
    void setUp() {
        originalWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.toAbsolutePath().toString());
        services = TestServices.create();
        router = mock(OutputRouter.class);
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
        System.setProperty("user.dir", originalWorkingDir);
    }

    private ActionOutcome run(String command, String... arguments) {
        CommandRegistry registry = services.registry();
        ChatCommand     chat     = new ChatCommand(registry, services.conversation(),
                                                   services.actionRules());
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);
            ActionPaths paths = new ActionPaths(chat, services.services().treeWalk(),
                                                services.services().foundFiles());
            return new ActionRun(chat, paths, services.services().safeguards()).run(
                    new AIAction(command, arguments, "look at it"),
                    new ChatContext(), registry);
        }
    }

    private FileQuestion questions() {
        return new FileQuestion(services.services().safeguards());
    }

    private SecurityValidator rules() {
        return services.services().safeguards().rules();
    }

    private void thePersonAnswers(boolean yes) {
        when(router.canPrompt()).thenReturn(true);
        when(router.getConfirmation(anyString())).thenReturn(yes);
    }

    private Path outside(String name, String content) throws Exception {
        Path file = elsewhere.resolve(name);
        Files.writeString(file, content);
        return file;
    }

    @Test
    void aYesOpensTheFile() throws Exception {
        Path file = outside("notes.txt", "the line the person allowed\n");
        thePersonAnswers(true);

        ActionOutcome outcome = run("read", file.toString());

        verify(router).getConfirmation(anyString());
        assertThat(outcome.success()).as("%s", outcome.output()).isTrue();
        assertThat(outcome.output()).contains("the line the person allowed");
    }

    @Test
    void aYesOpensAcredentialFileThatReadChecksAgainItself() throws Exception {
        // read keeps a sensitive-file check of its own; without the grant it refused the file the
        // person had just allowed.
        Path key = Files.writeString(project.resolve("id_rsa"), "a line of the key file\n");
        thePersonAnswers(true);

        ActionOutcome outcome = run("read", key.toString());

        verify(router).getConfirmation(anyString());
        assertThat(outcome.success()).as("%s", outcome.output()).isTrue();
        assertThat(outcome.output()).contains("a line of the key file");
    }

    @Test
    void aNoRefusesItAndSaysWhy() throws Exception {
        Path file = outside("notes.txt", "never shown\n");
        thePersonAnswers(false);

        ActionOutcome outcome = run("read", file.toString());

        assertThat(outcome.success()).isFalse();
        assertThat(outcome.output()).contains("the user declined to allow it")
                                  .contains("outside the project")
                                  .doesNotContain("never shown");
    }

    @Test
    void whereNobodyCanBeAskedTheRuleRefusesIt() throws Exception {
        Path file = outside("notes.txt", "never shown\n");
        when(router.canPrompt()).thenReturn(false);

        ActionOutcome outcome = run("read", file.toString());

        verify(router, never()).getConfirmation(anyString());
        assertThat(outcome.success()).isFalse();
        assertThat(outcome.output()).contains("was not opened, because")
                                  .doesNotContain("never shown");
    }

    @Test
    void aFileSandboxModeRefusesIsNotPutToAnybody() throws Exception {
        Path file = outside("deploy.sh", "echo never shown\n");
        thePersonAnswers(true);

        ActionOutcome outcome;
        try (SandboxedShell sandbox = SandboxedShell.allowing(services.settings().getSecurity(), "git")) {
            outcome = run("read", file.toString());
        }

        verify(router, never()).getConfirmation(anyString());
        assertThat(outcome.success()).isFalse();
    }

    @Test
    void oneQuestionCoversEveryFileAmultireadNames() throws Exception {
        Path first  = outside("a.txt", "first file\n");
        Path second = outside("b.txt", "second file\n");
        Files.writeString(project.resolve("inside.txt"), "inside file\n");
        thePersonAnswers(true);

        ActionOutcome outcome = run("multiread", "inside.txt", first.toString(), second.toString());

        verify(router, times(1)).getConfirmation(anyString());
        assertThat(outcome.output()).contains("inside file").contains("first file")
                                  .contains("second file");
    }

    @Test
    void theGrantEndsWithTheAction() throws Exception {
        Path file = outside("notes.txt", "x\n");

        boolean during = FileGrants.allowing(file.toString(),
                () -> rules().isFileAccessAllowed(file.toString()));

        assertThat(during).isTrue();
        assertThat(rules().isFileAccessAllowed(file.toString())).isFalse();
    }

    @Test
    void aMultireadGlobIsAskedAboutAsTheFilesItReads() throws Exception {
        // The question used to name the pattern, and the grant a name no file has, so every file
        // the glob matched was refused after the person said yes.
        outside("a.md", "first note\n");
        outside("b.md", "second note\n");
        thePersonAnswers(true);

        ActionOutcome outcome = run("multiread", elsewhere.resolve("*.md").toString());

        verify(router, times(1)).getConfirmation(anyString());
        assertThat(outcome.output()).contains("first note").contains("second note");
    }

    @Test
    void aGrepOfAdirectoryOutsideTheProjectSearchesItAfterAyes() throws Exception {
        outside("notes.txt", "the needle is here\n");
        thePersonAnswers(true);

        ActionOutcome outcome = run("grep", "needle", "--path", elsewhere.toString());

        verify(router, times(1)).getConfirmation(anyString());
        assertThat(outcome.output()).contains("the needle is here");
    }

    @Test
    void aCredentialFileBeneathAnAllowedDirectoryIsStillRefused() throws Exception {
        Path notes = outside("notes.txt", "x\n");
        Path key   = outside("id_rsa", "x\n");
        SecurityValidator rules = rules();

        FileGrants.allowing(elsewhere.toString(), () -> {
            assertThat(rules.isFileAccessAllowed(notes.toString())).isTrue();
            assertThat(rules.isFileAccessAllowed(key.toString()))
                    .as("the person was shown the directory, not the key file in it").isFalse();
            return null;
        });
    }

    @Test
    void aFileThatDoesNotExistIsNotPutToThePerson() {
        thePersonAnswers(true);

        ActionOutcome outcome = run("read", elsewhere.resolve("missing.txt").toString());

        verify(router, never()).getConfirmation(anyString());
        assertThat(outcome.success()).isFalse();
        assertThat(outcome.output()).contains("was not opened, because");
    }

    @Test
    void inReadOnlyModeAwriteIsNotPutToThePerson() {
        thePersonAnswers(true);
        services.services().permissions().choose(PermissionMode.READ_ONLY);

        ActionOutcome outcome = run("write", elsewhere.resolve("new.txt").toString(), "text");

        verify(router, never()).getConfirmation(anyString());
        assertThat(outcome.success()).isFalse();
        assertThat(Files.exists(elsewhere.resolve("new.txt"))).isFalse();
    }

    @Test
    void aFileAcommandFindsWhileItRunsIsPutToThePerson() {
        // edit learns its files from the model's blocks, after the action was checked.
        Path file = elsewhere.resolve("found.txt");
        thePersonAnswers(true);

        WritePathPolicy.Decision during;
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);
            during = FileGrants.allowing(List.of(), () -> questions().decideWrite("edit", file));
        }

        verify(router).getConfirmation(anyString());
        assertThat(during.isAllowed()).isTrue();
        assertThat(WritePathPolicy.decide(file, rules()).isAllowed()).as("the yes ends with the action").isFalse();
    }

    @Test
    void outsideAmodelsActionNobodyIsAskedWhileAcommandRuns() {
        Path file = elsewhere.resolve("found.txt");
        thePersonAnswers(true);

        WritePathPolicy.Decision decision;
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);
            decision = questions().decideWrite("edit", file);
        }

        verify(router, never()).getConfirmation(anyString());
        assertThat(decision.isAllowed()).isFalse();
        assertThat(FileGrants.grant(file.toString())).as("no scope, so no grant").isFalse();
    }

    @Test
    void thePersonIsToldEveryRuleThatHoldsAfile() {
        String why = rules().whyFileIsHeld("/etc/hosts");

        assertThat(why).contains("outside the project").contains("protected system location");
    }

    @Test
    void anAbsoluteGlobIsWalkedFromItsOwnDirectory() {
        assertThat(GlobExpansion.literalPrefix("/data/notes/*.md")).isEqualTo("/data/notes");
        assertThat(GlobExpansion.literalPrefix("/*.md")).isEqualTo("/");
        assertThat(GlobExpansion.literalPrefix("src/**/*.java")).isEqualTo("src");
        assertThat(GlobExpansion.literalPrefix("*.java")).isEqualTo(".");
    }

    @Test
    void multireadsPathsAreItsArgumentsWithoutItsOptions() {
        assertThat(MultiReadCommand.pathArguments(new String[] {
                "a.txt", "--limit", "20", "-o", "3", "b.txt", "--max-files", "4",
                "--max-total-lines", "100", "-l", "5", "src/*.java"}))
                .containsExactly("a.txt", "b.txt", "src/*.java");
    }
}
