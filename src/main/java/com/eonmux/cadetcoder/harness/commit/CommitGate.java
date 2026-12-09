package com.eonmux.cadetcoder.harness.commit;

import com.eonmux.cadetcoder.harness.budget.Budget;
import com.eonmux.cadetcoder.harness.certify.Certificate;
import com.eonmux.cadetcoder.harness.certify.HeldSteps;
import com.eonmux.cadetcoder.harness.env.Environment;
import com.eonmux.cadetcoder.harness.env.StepOutcome;
import com.eonmux.cadetcoder.harness.ledger.Ledger;
import com.eonmux.cadetcoder.harness.ledger.Transition;
import com.eonmux.cadetcoder.harness.model.GroundingException;
import com.eonmux.cadetcoder.harness.model.WorldModel;
import com.eonmux.cadetcoder.harness.plan.PlanAudit;
import com.eonmux.cadetcoder.harness.plan.Planner;
import com.eonmux.cadetcoder.harness.plan.SimulatedStep;
import com.eonmux.cadetcoder.harness.plan.Simulation;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The only channel from thinking to acting.
 *
 * <h2>Why a plan is committed against a certificate rather than against a model</h2>
 *
 * <p>Anyone can hold a model. What entitles an agent to act on one is evidence that it survived
 * everything that has already happened, and that evidence is about a particular ledger. Passing the
 * certificate in makes the claim explicit and checkable at the moment of acting: it must be about
 * this model, it must be about the ledger as it stands, and -- unless the policy says a contradicted
 * model may still be explored with -- it must have held. There is no installed model to quietly go
 * stale behind the agent's back.</p>
 *
 * <h2>Why the plan is simulated first</h2>
 *
 * <p>Simulating is the last chance to find out that the model breaks on step four before the first
 * three have happened, and it is the only way to know which rules each step turns on. Steps that
 * reach a rule nothing has ever exercised are experiments, and a plan that walks confidently through
 * four of them in a row has learned nothing from any of them: the plan is cut off at the first, so
 * its outcome is observed before anything depends on it.</p>
 *
 * <h2>Why the gate remembers nothing</h2>
 *
 * <p>Where the world is, is read from the ledger every time. A cached observation is a second
 * version of the truth that drifts the moment anything else acts, and two gates on the same ledger
 * would disagree about a world they share. The ledger's last recorded observation is the world as of
 * the last thing that happened to it; only an empty ledger has to ask the environment.</p>
 */
public final class CommitGate {

    /** How far a plan that turns on a rule nothing has exercised is allowed to run. */
    private enum Reach {
        /** Stop at the first untested step, as the policy says. */
        CUT_AT_UNTESTED,
        /** Run it all: the plan is deliberately an experiment. */
        IN_FULL
    }

    /** One request to act: the plan, the evidence offered for it, and how far it may run. */
    private record Request(WorldModel model, Certificate certificate, List<Object> actions,
                           Reach reach, String note) {
    }

    /**
     * What the gate decided to run of a request, and what it ran on.
     *
     * @param state       where the model thinks the world is, or {@code null} for a blind probe
     * @param simulation  the plan as the model runs it, or {@code null} for a blind probe
     * @param truncatedAt the first untested step the plan stops at, or {@code null}
     * @param count       how many of the plan's actions will run
     */
    private record Decision(Request request, Object state, Simulation simulation, PlanAudit audit,
                            Integer truncatedAt, int count) {
    }

    private final Channel      channel;
    private final CommitPolicy policy;

    /**
     * @param env    the world to act on
     * @param ledger where everything that happens is recorded
     * @param budget what acting is paid from
     * @param policy what the gate lets through, and on what evidence
     * @throws IllegalArgumentException if any of them is missing
     */
    public CommitGate(Environment env, Ledger ledger, Budget budget, CommitPolicy policy) {
        if (env == null || ledger == null || budget == null || policy == null) {
            throw new IllegalArgumentException("a commit gate needs a world, a ledger, a budget and "
                                               + "a policy");
        }
        this.channel = new Channel(env, ledger, budget);
        this.policy  = policy;
    }

    /** What this policy allows, as the agent is told it. */
    public CommitPolicy policy() {
        return policy;
    }

    /** Where the world is: what the ledger last recorded, or what the environment says. */
    public Object observation() {
        return channel.observation();
    }

    /**
     * Starts a new episode, recording the reset as a transition like any other.
     *
     * @param note why the run started over, or {@code null}
     * @return what can be seen at the start of the new episode
     */
    public Object reset(String note) {
        Object           before = observation();
        Object           after  = channel.env().reset();
        List<Transition> last   = channel.ledger().tail(1);
        int              next   = last.isEmpty() ? 0 : last.get(0).episode() + 1;
        Transition proposal = Transition.proposal(next, before, Environment.RESET_ACTION,
                                                  StepOutcome.of(after));
        channel.ledger().append(note == null || note.isEmpty() ? proposal
                                                               : proposal.annotated(note),
                                channel.budget().clock().instant());
        channel.budget().countReset();
        return after;
    }

    /**
     * Acts with no model at all, to find out what the world does.
     *
     * @param actions the actions to take
     * @return what happened
     */
    public CommitResult probe(List<Object> actions) {
        return probe(actions, null);
    }

    /**
     * Acts with no model at all, to find out what the world does.
     *
     * @param actions the actions to take
     * @param note    a line for whoever reads the ledger later, or {@code null}
     * @return what happened
     */
    public CommitResult probe(List<Object> actions, String note) {
        return run(new Request(null, null, actions, Reach.CUT_AT_UNTESTED, note));
    }

    /**
     * Acts on a model, on the evidence that it has survived everything so far.
     *
     * @param model       the theory the plan was made in
     * @param certificate what a replay of the ledger established about it
     * @param actions     the plan
     * @return what happened
     */
    public CommitResult commit(WorldModel model, Certificate certificate, List<Object> actions) {
        return commit(model, certificate, actions, null);
    }

    /**
     * Acts on a model, on the evidence that it has survived everything so far, stopping where the
     * policy says at the first step that turns on a rule nothing has exercised.
     *
     * @param model       the theory the plan was made in
     * @param certificate what a replay of the ledger established about it
     * @param actions     the plan
     * @param note        a line for whoever reads the ledger later, or {@code null}
     * @return what happened
     */
    public CommitResult commit(WorldModel model, Certificate certificate, List<Object> actions,
                               String note) {
        requireModel(model);
        return run(new Request(model, certificate, actions, Reach.CUT_AT_UNTESTED, note));
    }

    /**
     * Acts on a model as {@link #commit} does, but runs the whole plan: it is deliberately an
     * experiment, so a step that turns on an untested rule does not stop it.
     *
     * @param model       the theory the plan was made in
     * @param certificate what a replay of the ledger established about it
     * @param actions     the plan
     * @param note        a line for whoever reads the ledger later, or {@code null}
     * @return what happened
     */
    public CommitResult experiment(WorldModel model, Certificate certificate, List<Object> actions,
                                   String note) {
        requireModel(model);
        return run(new Request(model, certificate, actions, Reach.IN_FULL, note));
    }

    private static void requireModel(WorldModel model) {
        if (model == null) {
            throw new IllegalArgumentException("committing needs a model; use probe to act without "
                                               + "one");
        }
    }

    private CommitResult run(Request request) {
        String refusal = Refusals.size(request.actions(), policy);
        if (refusal == null) {
            refusal = request.model() == null
                      ? Refusals.blind(request.actions(), policy)
                      : Refusals.certificate(request.model(), request.certificate(),
                                             channel.ledger(), policy);
        }
        if (refusal != null) {
            return CommitResult.refused(refusal);
        }
        return request.model() == null ? blind(request) : planned(request);
    }

    private CommitResult blind(Request request) {
        String refusal = Refusals.reversibility(channel.env(), request.actions(), policy,
                                                PlanEvidence.none());
        if (refusal != null) {
            return CommitResult.refused(refusal);
        }
        return act(new Decision(request, null, null, PlanAudit.nothing(), null,
                                request.actions().size()));
    }

    private CommitResult planned(Request request) {
        Object state;
        try {
            state = request.model().regroundedOn(observation(),
                                                 request.certificate().finalState());
        } catch (GroundingException failure) {
            return CommitResult.refused("this model cannot ground the observation the world is at: "
                                        + failure.getMessage());
        }
        Simulation simulation = Planner.simulate(request.model(), state, request.actions());
        if (!simulation.ok()) {
            return CommitResult.refused("the plan does not simulate: step " + simulation.errorAt()
                                        + ": " + simulation.error());
        }
        Decision decision = decided(request, state, simulation);
        String   refusal  = Refusals.reversibility(
                channel.env(), request.actions().subList(0, decision.count()), policy,
                new PlanEvidence(request.model(), request.certificate(), decision.audit()));
        if (refusal != null) {
            return CommitResult.refused(refusal);
        }
        if (decision.count() == 0) {
            return CommitResult.nothingRan(decision.truncatedAt(), decision.audit(),
                                           request.certificate());
        }
        return act(decision);
    }

    /** How much of a plan that simulates will run, given what its steps turn on. */
    private Decision decided(Request request, Object state, Simulation simulation) {
        PlanAudit audit = Planner.audit(simulation, request.certificate().coverage().hit());
        if (audit.clean() || request.reach() == Reach.IN_FULL) {
            return new Decision(request, state, simulation, audit, null, request.actions().size());
        }
        int truncatedAt = audit.firstUntested();
        int count       = policy.untested() == UntestedRule.AFTER ? truncatedAt + 1 : truncatedAt;
        return new Decision(request, state, simulation, audit, truncatedAt, count);
    }

    private CommitResult act(Decision decision) {
        Request   request   = decision.request();
        Execution execution = new Execution(channel, request.model(), decision.state(),
                                            request.note());
        execution.run(request.actions(), decision.count());

        CommitStatus status    = execution.status();
        String       reason    = execution.reason();
        Integer      truncated = null;
        if (status == CommitStatus.COMPLETED && decision.truncatedAt() != null) {
            status    = CommitStatus.TRUNCATED_UNTESTED;
            truncated = decision.truncatedAt();
            reason    = "the plan stopped at the first step that exercised an untested rule; look at "
                        + "what happened, then certify and plan again";
        }
        Certificate after = carried(request.certificate(), decision.simulation(), execution);
        return new CommitResult(status, execution.indices(), execution.observation(),
                                execution.flags(), execution.surprise(), reason, truncated,
                                decision.audit(), after);
    }

    /**
     * The certificate as it stands after the commit.
     *
     * <p>Steps that were checked live and held were checked by the same code the replay uses, so
     * carrying the certificate over them costs one step each instead of one whole ledger. A surprise
     * is the case where that would be a lie, so the certificate is left exactly where it was --
     * behind the ledger, and no longer covering its head.</p>
     */
    private Certificate carried(Certificate certificate, Simulation simulation,
                                Execution execution) {
        if (certificate == null) {
            return null;
        }
        if (execution.status() == CommitStatus.SURPRISE) {
            return certificate;
        }
        int                 executed = execution.indices().size();
        Set<String>         hit      = new LinkedHashSet<>();
        List<SimulatedStep> steps    = simulation.steps();
        for (int at = 0; at < executed && at < steps.size(); at++) {
            hit.addAll(steps.get(at).arms());
        }
        Ledger ledger = channel.ledger();
        return certificate.extended(ledger.head(), ledger.size(),
                                    new HeldSteps(executed, hit, execution.state()));
    }
}
