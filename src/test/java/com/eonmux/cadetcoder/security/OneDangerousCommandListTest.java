package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.ai.parsing.ParsedAction;
import com.eonmux.cadetcoder.ai.parsing.ParsingContext;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.ui.ConsoleNotices;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The verbs CadetCoder holds for the person must be one list, not two that disagree.
 *
 * <p>Two classes named {@code SecurityValidator} each declared their own set of dangerous commands.
 * {@code ai.parsing.SecurityValidator} screens what the MODEL proposes and flags a violation;
 * {@code security.SecurityValidator} is the gate {@code bash} consults before starting a process,
 * and it refuses outright. The screen knew about {@code chmod}, {@code chown}, {@code halt},
 * {@code init}, {@code useradd}, {@code userdel}, {@code iptables}, {@code ufw}, {@code mount},
 * {@code umount} and {@code fsck}; the gate did not. So the tool declared a command too dangerous
 * for the model to suggest and then ran it when the user typed it -- {@code /bash "chmod -R 777 /"},
 * {@code /bash halt} and {@code /bash "iptables -F"} all executed.</p>
 *
 * <p>The drift ran the other way too: the gate refused {@code killall}, {@code pkill} and the
 * {@code mkfs.ext4} family, which the screen let through unflagged.</p>
 *
 * <p>Neither list is a policy on its own. There is one answer to "does this verb need the
 * person's approval?", so these tests hold both gates to it. The gate puts such a verb to the
 * person; the screen flags it with a warning that says so, and refuses none of them.</p>
 */
public class OneDangerousCommandListTest {

    private SecurityValidator                                  gate;
    private com.eonmux.cadetcoder.ai.parsing.SecurityValidator screen;

    @Before
    public void setUp() {
        SecurityConfig security = new Configuration().getSecurity();
        gate   = new SecurityValidator(security);
        screen = new com.eonmux.cadetcoder.ai.parsing.SecurityValidator(
                new Safeguards(gate, security, new PermissionModes(security),
                               new ConsoleNotices()));
    }

    private void assertGateRefuses(String command) {
        assertThat(gate.isCommandExecutionAllowed(command))
                .as("`%s` is a command this tool must not run on its own", command)
                .isFalse();
    }

    private void assertGateAllows(String command) {
        assertThat(gate.isCommandExecutionAllowed(command))
                .as("`%s` is ordinary work and must keep running", command)
                .isTrue();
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
                     .anyMatch(warning -> warning.startsWith("Needs approval to run: "));
    }

    private void assertScreenFlags(String command, String why) {
        assertThat(screenFlags(command)).as(why, command).isTrue();
    }

    /** What the model was forbidden to propose, the user could type. */
    @Test
    public void theShellGateRefusesWhatTheModelScreenCallsDangerous() {
        assertGateRefuses("chmod -R 777 /home/build/app");
        assertGateRefuses("chown -R nobody /home/build/app");
        assertGateRefuses("halt");
        assertGateRefuses("init 0");
        assertGateRefuses("iptables -F");
        assertGateRefuses("ufw disable");
        assertGateRefuses("mount /home/build/image /home/build/mnt");
        assertGateRefuses("umount /home/build/mnt");
        assertGateRefuses("fsck -y");
        assertGateRefuses("useradd attacker");
        assertGateRefuses("userdel builder");
    }

    /** And what the gate refused, the model could propose unflagged. */
    @Test
    public void theModelScreenFlagsWhatTheShellGateRefuses() {
        assertScreenFlags("killall -9 java", "%s ends processes the gate already refuses to end");
        assertScreenFlags("pkill firefox", "%s ends processes the gate already refuses to end");
        assertScreenFlags("mkfs.ext4 /dev/sda", "%s is the very command the gate names in full");
    }

    /**
     * A denylist that enumerates {@code mkfs.ext4}, {@code mkfs.ext3}, {@code mkfs.xfs} and
     * {@code mkfs.btrfs} is a list of the filesystems whoever wrote it happened to think of.
     * {@code mkfs.vfat} formats a disk exactly as thoroughly.
     */
    @Test
    public void theWholeMakeFilesystemFamilyIsRefusedNotJustTheEnumeratedMembers() {
        assertGateRefuses("mkfs.vfat /home/build/image");
        assertGateRefuses("mkfs.f2fs /home/build/image");
        assertThat(screenFlags("mkfs.vfat /home/build/image"))
                .as("the screen must know the same family")
                .isTrue();
    }

    /**
     * The guarantee itself, stated once and driven off the list rather than off a copy of it.
     *
     * <p>The two gates disagreed because each was written against its own transcription. Reading
     * both from {@link DangerousCommands} is what makes them the same rule; this asserts that they
     * still are, for every name, so a verb added for one gate cannot go missing from the other.</p>
     */
    @Test
    public void bothGatesHonourEveryNameOnTheOneList() {
        for (String verb : DangerousCommands.names()) {
            assertGateRefuses(verb);
            assertThat(screenFlags(verb + " something"))
                    .as("`%s` is refused by the shell gate and must be flagged for the model too", verb)
                    .isTrue();
        }
    }

    /**
     * The gate identifies the PROGRAM, not every word on the line, and that has to stay true:
     * {@code init} is a verb of {@code git} and {@code npm} long before it is a system command.
     */
    @Test
    public void ordinaryWorkStillRuns() {
        assertGateAllows("git status");
        assertGateAllows("git init");
        assertGateAllows("npm run build");
        assertGateAllows("mvn -o -B test");
        assertGateAllows("ls -la");
        assertGateAllows("echo hello");
        assertGateAllows("/usr/bin/git log --oneline");
    }
}
