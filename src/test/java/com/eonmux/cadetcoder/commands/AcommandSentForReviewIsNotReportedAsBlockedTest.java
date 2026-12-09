package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.logging.ObservabilityLogger;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the shell gate prints before a command runs.
 *
 * <h2>The defects</h2>
 *
 * <ul>
 *   <li>Every command the screen could not read printed "Security: COMMAND_VALIDATION - BLOCKED",
 *       and then the safety check allowed it and it ran.</li>
 *   <li>{@code -n reset.sh}, written for {@code bash -n reset.sh}, ran as {@code bash -c "-n
 *       reset.sh"}, which bash reads as more options: "bash: - : invalid option".</li>
 * </ul>
 */
public class AcommandSentForReviewIsNotReportedAsBlockedTest {

    private UiConfig ui;
    private int                    verbosity;
    private TestOutputCapture      output;

    @Before
    public void setUp() {
        ui        = TestServices.create().settings().getUi();
        verbosity = ui.getVerbosityLevel();
        ui.setVerbosityLevel(UiConfig.VERBOSITY.MINIMAL.ordinal());
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        ui.setVerbosityLevel(verbosity);
    }

    @Test
    public void aCommandSentForReviewPrintsNoWarning() {
        ObservabilityLogger.forComponent("test")
                .securityEvent("COMMAND_VALIDATION", "Command validation for: chmod +x a.sh",
                               SecurityOutcome.SENT_FOR_REVIEW);

        assertThat(output.getAllOutput()).doesNotContain("BLOCKED").doesNotContain("Security:");
    }

    @Test
    public void aRefusalIsStillPrinted() {
        ObservabilityLogger.forComponent("test")
                .securityEvent("COMMAND_VALIDATION", "Command validation for: rm -rf /",
                               SecurityOutcome.BLOCKED);

        assertThat(output.getAllOutput()).contains("COMMAND_VALIDATION - BLOCKED");
    }

    @Test
    public void aLineThatStartsWithAnOptionIsNamedAsOne() {
        assertThat(CommandGate.optionInPlaceOfProgram("-n /project/reset.sh")).isEqualTo("-n");
        assertThat(CommandGate.optionInPlaceOfProgram("  --version")).isEqualTo("--version");
        assertThat(CommandGate.optionInPlaceOfProgram("bash -n reset.sh")).isNull();
        assertThat(CommandGate.optionInPlaceOfProgram("echo -n hi")).isNull();
    }
}
