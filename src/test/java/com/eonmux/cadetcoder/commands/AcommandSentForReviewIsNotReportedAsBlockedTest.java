package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.ConfigManager;
import com.eonmux.cadetcoder.logging.ObservabilityLogger;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Answers;
import org.mockito.MockedStatic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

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

    private MockedStatic<ConfigManager> configMock;
    private TestOutputCapture           output;

    @Before
    public void setUp() {
        ConfigManager manager = mock(ConfigManager.class, Answers.RETURNS_DEEP_STUBS);
        when(manager.getConfig().getUi().getVerbosityLevel()).thenReturn(0);
        configMock = mockStatic(ConfigManager.class);
        configMock.when(ConfigManager::getInstance).thenReturn(manager);
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        configMock.close();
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
