package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.security.SecurityValidator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The screen's own warnings, beside the gate's verdict on the programs a line runs. */
class ShellLineScreenTest {

    private final ShellLineScreen screen =
            new ShellLineScreen(new SecurityValidator(new SecurityConfig()));

    @Test
    void aLineThatReachesTheNetworkIsWarnedAbout() {
        SecurityFindings findings = new SecurityFindings();

        screen.screen("curl https://example.com", findings);

        assertThat(findings.result().getWarnings()).contains("Network command detected: curl https://example.com");
    }

    @Test
    void aChainedLineIsWarnedAbout() {
        SecurityFindings findings = new SecurityFindings();

        screen.screen("ls && pwd", findings);

        assertThat(findings.violationCount()).isZero();
        assertThat(findings.result().getWarnings())
            .containsExactly("Complex bash command with potential injection vectors");
    }

    @Test
    void aPlainLineRaisesNothing() {
        SecurityFindings findings = new SecurityFindings();

        screen.screen("ls -la src", findings);

        assertThat(findings.violationCount()).isZero();
        assertThat(findings.warningCount()).isZero();
    }
}
