package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.SecurityConfig;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A command the gate cannot read does not stop it from reading the rest of the line.
 *
 * <h2>The defect</h2>
 *
 * <p>{@code screenCommand} returned the first verdict that was not "allowed", and an "unclear"
 * verdict is one. In {@code ./build.sh && rm -rf work} the script file is unclear, so {@code rm}
 * was never looked at. The line went to the approval step as "it runs a script file"; with
 * {@code commandApproval auto} the model settled that question, and with {@code --force} nothing
 * did, so {@code rm} ran. What only the person may allow, anywhere on the line, must win over
 * "cannot tell", so the question goes to the person and never to the model.</p>
 */
public class AcommandTheGateCannotReadDoesNotHideTheNextTest {

    private SecurityConfig security;
    private SecurityValidator            gate;

    @Before
    public void setUp() {
        security = new Configuration().getSecurity();
        gate     = new SecurityValidator(security);
    }

    private void assertHeldForThePerson(String line) {
        SecurityValidator.CommandScreening verdict = gate.screenCommand(line);
        assertThat(verdict.allowed()).as("`%s` runs rm", line).isFalse();
        assertThat(verdict.personOnly())
                .as("`%s` is put to the person, not left for the model to approve", line)
                .isTrue();
        assertThat(verdict.reason()).contains("'rm'");
    }

    @Test
    public void alistedProgramAfterAscriptFileIsHeldForThePerson() {
        assertHeldForThePerson("./build.sh && rm -rf work");
        assertHeldForThePerson("./build.sh; rm -rf work");
    }

    @Test
    public void alistedProgramAfterAprogramBuiltByExpansionIsHeldForThePerson() {
        assertHeldForThePerson("\"$EDITOR\" notes.txt; rm -rf work");
    }

    @Test
    public void aprotectedPathHandedToAscriptFileIsHeldForThePerson() {
        SecurityValidator.CommandScreening verdict = gate.screenCommand("./x.sh /etc/shadow");

        assertThat(verdict.allowed()).isFalse();
        assertThat(verdict.personOnly()).isTrue();
        assertThat(verdict.reason()).contains("protected system location");
    }

    @Test
    public void thePersonIsToldEveryReason() {
        SecurityValidator.CommandScreening verdict = gate.screenCommand("sudo ls; rm -rf work");

        assertThat(verdict.personOnly()).isTrue();
        assertThat(verdict.reason()).contains("'sudo'").contains("'rm'");
    }

    @Test
    public void whatSandboxModeForbidsIsRefusedEvenWhereThePersonWouldBeAsked() {
        // A question whose yes changes nothing is not a question: sandbox mode refuses the program
        // whatever the person says, so the line is refused and nobody is asked.
        security.setSandboxMode(true);
        security.setAllowedCommands(new String[] {"git"});
        SecurityValidator sandboxed = new SecurityValidator(security);

        for (String line : new String[] {"dd if=/dev/zero of=/dev/sda", "git status; sudo ls",
                                         "sudo ls; git status"}) {
            SecurityValidator.CommandScreening verdict = sandboxed.screenCommand(line);
            assertThat(verdict.allowed()).as(line).isFalse();
            assertThat(verdict.reconsiderable()).as("%s is refused outright", line).isFalse();
            assertThat(verdict.reason()).as(line).contains("sandbox mode");
        }
    }

    @Test
    public void alineWhoseOnlyDoubtIsTheScriptIsStillLeftForApproval() {
        SecurityValidator.CommandScreening verdict = gate.screenCommand("./build.sh && git status");

        assertThat(verdict.allowed()).isFalse();
        assertThat(verdict.reconsiderable()).isTrue();
        assertThat(verdict.reason()).contains("script file");
    }
}
