package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.ai.parsing.SecurityValidator.SecurityLevel;
import com.eonmux.cadetcoder.ai.parsing.SecurityValidator.ValidationResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityFindingsTest {

    @Test
    void nothingFoundIsAValidLowRiskResult() {
        ValidationResult result = new SecurityFindings().result();

        assertThat(result.isValid()).isTrue();
        assertThat(result.getRiskLevel()).isEqualTo(SecurityLevel.LOW);
    }

    @Test
    void aRefusalMakesTheResultInvalidAndHighRisk() {
        SecurityFindings findings = new SecurityFindings();

        findings.refuse("no");

        assertThat(findings.violationCount()).isOne();
        assertThat(findings.level()).isEqualTo(SecurityLevel.HIGH);
        assertThat(findings.result().isValid()).isFalse();
        assertThat(findings.result().getViolations()).containsExactly("no");
    }

    @Test
    void aWarningRaisesTheRiskButLeavesTheResultValid() {
        SecurityFindings findings = new SecurityFindings();

        findings.warn("careful", SecurityLevel.MEDIUM);

        assertThat(findings.warningCount()).isOne();
        assertThat(findings.level()).isEqualTo(SecurityLevel.MEDIUM);
        assertThat(findings.result().isValid()).isTrue();
        assertThat(findings.result().getWarnings()).containsExactly("careful");
    }

    @Test
    void theRiskOnlyEverRises() {
        SecurityFindings findings = new SecurityFindings();

        findings.raiseTo(SecurityLevel.HIGH);
        findings.warn("minor", SecurityLevel.LOW);

        assertThat(findings.level()).isEqualTo(SecurityLevel.HIGH);
    }
}
