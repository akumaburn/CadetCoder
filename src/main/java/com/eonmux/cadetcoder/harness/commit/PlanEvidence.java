package com.eonmux.cadetcoder.harness.commit;

import com.eonmux.cadetcoder.harness.certify.Certificate;
import com.eonmux.cadetcoder.harness.model.WorldModel;
import com.eonmux.cadetcoder.harness.plan.PlanAudit;

/**
 * What stands behind a plan when the gate asks whether a step may happen.
 *
 * @param model       the theory the plan was made in, or {@code null} for a blind probe
 * @param certificate what a replay of the ledger established about it, or {@code null}
 * @param audit       which steps turn on rules nothing has exercised
 */
record PlanEvidence(WorldModel model, Certificate certificate, PlanAudit audit) {

    /** A probe with no model behind it. */
    static PlanEvidence none() {
        return new PlanEvidence(null, null, PlanAudit.nothing());
    }

    /** Whether a green certified model stands behind the plan. */
    boolean certifiedGreen() {
        return model != null && certificate != null && certificate.green();
    }
}
