package com.eonmux.cadetcoder.harness.commit;

import com.eonmux.cadetcoder.harness.budget.Budget;
import com.eonmux.cadetcoder.harness.env.Environment;
import com.eonmux.cadetcoder.harness.ledger.Ledger;
import com.eonmux.cadetcoder.harness.ledger.Transition;

import java.util.List;

/**
 * What acting goes through: the world, the ledger that records what it did, and the budget that
 * pays for it.
 *
 * <p>Where the world is, is read from the ledger every time rather than remembered; see
 * {@link CommitGate}. Not thread-safe; one run uses it at a time.</p>
 */
final class Channel {

    private final Environment env;
    private final Ledger      ledger;
    private final Budget      budget;

    Channel(Environment env, Ledger ledger, Budget budget) {
        this.env    = env;
        this.ledger = ledger;
        this.budget = budget;
    }

    Environment env() {
        return env;
    }

    Ledger ledger() {
        return ledger;
    }

    Budget budget() {
        return budget;
    }

    /** Where the world is: what the ledger last recorded, or what the environment says. */
    Object observation() {
        List<Transition> last = ledger.tail(1);
        return last.isEmpty() ? env.observe() : last.get(0).obsAfter();
    }

    /** The episode the last recorded transition belongs to, or the first before there is one. */
    int episode() {
        List<Transition> last = ledger.tail(1);
        return last.isEmpty() ? 0 : last.get(0).episode();
    }
}
