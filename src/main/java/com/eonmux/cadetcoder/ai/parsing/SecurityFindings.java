package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.ai.parsing.SecurityValidator.SecurityLevel;
import com.eonmux.cadetcoder.ai.parsing.SecurityValidator.ValidationResult;

import java.util.ArrayList;
import java.util.List;

/**
 * What the screens found about one action, gathered as they run.
 *
 * <p>The risk level only ever rises: each finding raises it to at least its own level. A violation
 * is a refusal and always raises it to {@link SecurityLevel#HIGH}. Belongs to one screening on one
 * thread.</p>
 */
final class SecurityFindings {

    private final List<String> violations = new ArrayList<>();
    private final List<String> warnings   = new ArrayList<>();
    private SecurityLevel      level      = SecurityLevel.LOW;

    /**
     * Records a refusal.
     *
     * @param violation why the action is refused
     */
    void refuse(String violation) {
        violations.add(violation);
        raiseTo(SecurityLevel.HIGH);
    }

    /**
     * Records something worth saying without refusing.
     *
     * @param warning what to say
     * @param atLeast the level the finding raises the risk to
     */
    void warn(String warning, SecurityLevel atLeast) {
        warnings.add(warning);
        raiseTo(atLeast);
    }

    /**
     * Raises the risk level without a message.
     *
     * @param atLeast the level to raise it to; a lower one leaves it as it is
     */
    void raiseTo(SecurityLevel atLeast) {
        if (atLeast.ordinal() > level.ordinal()) {
            level = atLeast;
        }
    }

    /** @return how many refusals have been recorded */
    int violationCount() {
        return violations.size();
    }

    /** @return how many warnings have been recorded */
    int warningCount() {
        return warnings.size();
    }

    /** @return the risk level found so far */
    SecurityLevel level() {
        return level;
    }

    /** @return the findings as the screen reports them */
    ValidationResult result() {
        return new ValidationResult(level, violations, warnings);
    }
}
