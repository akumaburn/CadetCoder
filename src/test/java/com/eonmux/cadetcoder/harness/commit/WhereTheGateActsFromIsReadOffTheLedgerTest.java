package com.eonmux.cadetcoder.harness.commit;

import com.eonmux.cadetcoder.harness.budget.Budget;
import com.eonmux.cadetcoder.harness.budget.BudgetLimits;
import com.eonmux.cadetcoder.harness.certify.Certification;
import com.eonmux.cadetcoder.harness.certify.Certificate;
import com.eonmux.cadetcoder.harness.env.Corridor;
import com.eonmux.cadetcoder.harness.env.StepOutcome;
import com.eonmux.cadetcoder.harness.ledger.Ledger;
import com.eonmux.cadetcoder.harness.ledger.Transition;
import com.eonmux.cadetcoder.harness.model.WorldModel;
import com.eonmux.cadetcoder.harness.model.lang.LanguageGuide;
import com.eonmux.cadetcoder.harness.plan.PlanAudit;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the gate takes the world to be, and what it holds a plan up against.
 *
 * <p>The gate never remembers where the world is: it reads the last thing the ledger recorded, and
 * only asks the environment when nothing has been recorded yet. A plan is only as good as the
 * evidence that came with it, and a plan that came with none is not certified.</p>
 */
public class WhereTheGateActsFromIsReadOffTheLedgerTest {

    /** When the transitions this test records are written down. */
    private static final Instant WRITTEN_AT = Instant.parse("2026-03-01T09:00:00Z");

    @Rule
    public TemporaryFolder workspace = new TemporaryFolder();

    private Corridor corridor;
    private Ledger   ledger;
    private Channel  channel;

    @Before
    public void openTheChannel() throws IOException {
        corridor = new Corridor();
        ledger   = new Ledger(workspace.newFolder("ws").toPath().resolve("ledger.jsonl"));
        channel  = new Channel(corridor, ledger,
                               new Budget(BudgetLimits.unlimited(), TestClock.standing(), ManualTicker.standing()));
    }

    @Test
    public void beforeAnythingIsRecordedTheWorldIsAsTheEnvironmentSays() {
        Object observation = channel.observation();

        assertThat(observation).isEqualTo(Map.of("pos", 0));
        assertThat(channel.episode()).isZero();
    }

    @Test
    public void onceSomethingIsRecordedTheWorldIsWhereTheLedgerLeftIt() {
        ledger.append(Transition.proposal(3, Map.of("pos", 0), Corridor.move(1),
                                          StepOutcome.of(Map.of("pos", 1))), WRITTEN_AT);

        Object observation = channel.observation();

        assertThat(observation).isEqualTo(Map.of("pos", 1));
        assertThat(channel.episode()).isEqualTo(3);
    }

    @Test
    public void aPlanThatCameWithNoEvidenceIsNotCertified() {
        PlanEvidence evidence = PlanEvidence.none();

        assertThat(evidence.certifiedGreen()).isFalse();
        assertThat(evidence.audit()).isEqualTo(PlanAudit.nothing());
    }

    @Test
    public void aCertificateWithoutTheModelItWasIssuedForIsNotEnough() {
        WorldModel  model       = WorldModel.load(LanguageGuide.EXAMPLE);
        Certificate certificate = Certification.certify(model, ledger);

        PlanEvidence without = new PlanEvidence(null, certificate, PlanAudit.nothing());
        PlanEvidence with    = new PlanEvidence(model, certificate, PlanAudit.nothing());

        assertThat(without.certifiedGreen()).isFalse();
        assertThat(with.certifiedGreen()).isTrue();
    }
}
