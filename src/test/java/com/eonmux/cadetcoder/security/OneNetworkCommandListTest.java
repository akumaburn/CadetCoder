package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ai.SafetyCheck;
import com.eonmux.cadetcoder.ai.parsing.ParsedAction;
import com.eonmux.cadetcoder.ai.parsing.ParsingContext;
import com.eonmux.cadetcoder.commands.BashCommand;
import com.eonmux.cadetcoder.commands.CommandRegistry;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What counts as reaching the network must be one list, not two that disagree.
 *
 * <p>{@code security.allowRemoteExecution} is a single setting, and two places decided what it
 * governs. {@code BashCommand} kept {@code ssh scp rsync curl wget ftp sftp telnet nc netcat};
 * {@code ai.parsing.SecurityValidator} kept {@code curl wget ssh scp ftp telnet nc netcat ping
 * nslookup dig}. So with remote execution switched off the model was refused for proposing
 * {@code ping} while the user could type it, and {@code rsync} and {@code sftp} were refused at the
 * prompt but reached the model's screen unflagged.</p>
 *
 * <p>With the setting off, both put a line that reaches the network to the person, and refuse it
 * only where nobody can be asked.</p>
 *
 * <p>The screen also matched without a left word boundary -- {@code (curl|...)\s} -- so any word
 * ENDING in a tool's name was network access: {@code npm run sync watch} was refused for the
 * {@code nc} inside {@code sync}.</p>
 */
public class OneNetworkCommandListTest {

    private com.eonmux.cadetcoder.ai.parsing.SecurityValidator screen;
    private BashCommand                                        shell;
    private TestOutputCapture                                  output;
    private SecurityConfig                       securityConfig;
    private Safeguards                                         safeguards;

    @Before
    public void setUp() {
        TestServices services = TestServices.create();
        securityConfig = services.settings().getSecurity();
        securityConfig.setAllowedCommands(new String[0]);
        securityConfig.setAllowOutsideProject(true);
        securityConfig.setSandboxMode(false);
        securityConfig.setReadOnlyMode(false);
        securityConfig.setRequireConfirmation(false);
        securityConfig.setAllowRemoteExecution(false);
        securityConfig.setCommandApproval("ask");

        safeguards = services.services().safeguards();
        screen     = new com.eonmux.cadetcoder.ai.parsing.SecurityValidator(safeguards);
        SafetyCheck check = new SafetyCheck(services.completions(), new SafetyCheck.Evidence(
                safeguards.rules(), services.services().requests()));
        shell      = new BashCommand(new CommandRegistry(services.services().failures(),
                                                     services.services().queued(), ManualTicker.standing()),
                                 safeguards, check, ManualTicker.standing());
        output     = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    /**
     * Runs a command through the prompt's gate, with remote execution switched off and nobody to
     * ask, so the line the gate holds for the person is refused.
     */
    private void assertShellGateRefuses(String command) {
        int exitCode = shell.execute(command.split(" "));

        assertThat(exitCode)
                .as("`%s` reaches the network and remote execution is off", command)
                .isEqualTo(1);
        assertThat(output.getAllOutput())
                .as("`%s` reaches the network and remote execution is off", command)
                .contains("it reaches the network, and security.allowRemoteExecution is off");
    }

    private boolean screenFlags(String command) {
        ParsedAction action = new ParsedAction.Builder("bash")
                .addParameter("command", command)
                .setReasoning("Run a command")
                .build();
        return screen.validateAction(action,
                        new ParsingContext.Builder("do some work")
                                .workingDirectory(System.getProperty("user.dir"))
                                .build())
                     .getWarnings().stream()
                     .anyMatch(warning -> warning.startsWith("Needs approval to run: ")
                                          && warning.contains("it reaches the network"));
    }

    /** What the model was refused for proposing, the user could type. */
    @Test
    public void theShellGateRefusesWhatTheModelScreenCallsNetworkAccess() {
        assertShellGateRefuses("ping --version");
        assertShellGateRefuses("nslookup --version");
        assertShellGateRefuses("dig --version");
    }

    /** And what the prompt refused, the model could propose unflagged. */
    @Test
    public void theModelScreenFlagsWhatTheShellGateRefuses() {
        assertThat(screenFlags("rsync -a /home/build/src/ backup.example.com:/srv/"))
                .as("rsync is refused at the prompt and must be flagged for the model too")
                .isTrue();
        assertThat(screenFlags("sftp deploy@example.com"))
                .as("sftp is refused at the prompt and must be flagged for the model too")
                .isTrue();
    }

    /**
     * The guarantee itself, driven off the list rather than off a copy of it.
     */
    @Test
    public void bothGatesHonourEveryNameOnTheOneList() {
        for (String tool : NetworkCommands.names()) {
            assertShellGateRefuses(tool + " --version");
            assertThat(screenFlags(tool + " --version"))
                    .as("`%s` is refused at the prompt and must be flagged for the model too", tool)
                    .isTrue();
        }
    }

    /** A word that merely ENDS in a tool's name is a different word. */
    @Test
    public void aWordThatMerelyContainsAToolNameIsNotNetworkAccess() {
        assertThat(screenFlags("npm run sync watch"))
                .as("the `nc` inside `sync` is not netcat")
                .isFalse();
        assertThat(screenFlags("javac Encode.java"))
                .as("the `nc` inside `javac`'s arguments is not netcat")
                .isFalse();
    }

    /**
     * No third copy of the list, wherever it is spelled.
     *
     * <p>The two that existed were found because they disagreed. A source scan is what makes the
     * next one visible before it has had time to drift.</p>
     */
    @Test
    public void noOtherSourceKeepsItsOwnListOfNetworkTools() throws java.io.IOException {
        java.util.List<String> offenders = new java.util.ArrayList<>();
        java.nio.file.Path     sources   = java.nio.file.Paths.get("src", "main", "java");

        try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(sources)) {
            for (java.nio.file.Path file
                    : (Iterable<java.nio.file.Path>) walk.filter(p -> p.toString().endsWith(".java"))::iterator) {
                if (file.getFileName().toString().equals("NetworkCommands.java")) {
                    continue;
                }
                String source = java.nio.file.Files.readString(file);
                for (String tool : java.util.List.of("netcat", "nslookup", "telnet")) {
                    if (source.contains("\"" + tool + "\"")) {
                        offenders.add(file + " names \"" + tool + "\" itself");
                    }
                }
            }
        }

        assertThat(offenders)
                .as("a second list of network tools cannot help but drift from the first")
                .isEmpty();
    }

    /** Switching the setting on is what the setting is for. */
    @Test
    public void networkAccessIsAllowedOnceTheSettingSaysSo() {
        securityConfig.setAllowRemoteExecution(true);
        com.eonmux.cadetcoder.ai.parsing.SecurityValidator permissive =
                new com.eonmux.cadetcoder.ai.parsing.SecurityValidator(safeguards);

        ParsedAction action = new ParsedAction.Builder("bash")
                .addParameter("command", "curl https://example.com/spec.json")
                .setReasoning("Fetch a spec")
                .build();

        assertThat(permissive.validateAction(action,
                        new ParsingContext.Builder("fetch the spec")
                                .workingDirectory(System.getProperty("user.dir"))
                                .build())
                             .getViolations())
                .noneMatch(violation -> violation.startsWith("Network access not allowed"));
        assertThat(screen.validateAction(action, new ParsingContext.Builder("fetch the spec")
                                .workingDirectory(System.getProperty("user.dir"))
                                .build())
                         .getViolations())
                .as("with the setting off the line is put to the person, never refused while parsing")
                .noneMatch(violation -> violation.startsWith("Network access not allowed"));
    }
}
