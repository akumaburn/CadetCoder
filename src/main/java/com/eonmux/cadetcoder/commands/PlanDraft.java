package com.eonmux.cadetcoder.commands;

/**
 * The plan being collected in plan mode, and whether one is.
 *
 * <p>One exists per program run, made by the composition root and handed to every {@code plan}
 * command it builds. A plan is made over several invocations -- {@code plan} to enter, lines typed,
 * {@code plan --exit} to leave -- and each registry has a {@code plan} command of its own, so the
 * plan cannot live in any one of them.</p>
 *
 * <p>Thread-safe: every read and write is made under the instance's lock, and a read returns a
 * snapshot, so no caller sees plan mode on with a half-written plan.</p>
 */
public final class PlanDraft {

    private final StringBuilder plan = new StringBuilder();
    private       boolean       collecting;

    /**
     * What leaving plan mode found.
     *
     * @param wasCollecting whether a plan was being collected
     * @param plan          the plan collected, one line per step; empty when there is none
     */
    record Exit(boolean wasCollecting, String plan) {
    }

    /** @return whether a plan is being collected */
    public synchronized boolean isCollecting() {
        return collecting;
    }

    /** @return the plan collected so far, one line per step; empty when there is none */
    public synchronized String text() {
        return plan.toString();
    }

    /**
     * Enters plan mode with a new plan.
     *
     * @param opening the words the plan opens with, which become its first line; none for no line
     * @return {@code false}, and nothing changed, when plan mode was already on
     */
    synchronized boolean begin(String... opening) {
        if (collecting) {
            return false;
        }
        collecting = true;
        plan.setLength(0);
        if (opening.length > 0) {
            plan.append(String.join(" ", opening)).append('\n');
        }
        return true;
    }

    /** @param line one more line of the plan */
    synchronized void append(String line) {
        plan.append(line).append('\n');
    }

    /**
     * Leaves plan mode, keeping the plan until {@link #clear()} so it can still be read while it is
     * acted on.
     *
     * @return whether plan mode was on, and the plan it held
     */
    synchronized Exit leave() {
        boolean was = collecting;
        collecting = false;
        return new Exit(was, plan.toString());
    }

    /** Forgets the plan, once it has been recorded. */
    synchronized void clear() {
        plan.setLength(0);
    }
}
