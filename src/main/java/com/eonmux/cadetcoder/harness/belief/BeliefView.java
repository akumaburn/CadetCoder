package com.eonmux.cadetcoder.harness.belief;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The beliefs as the agent is shown them: what is still true, then what is still unknown, then what
 * died and why.
 *
 * <p>Stateless, and so safe to use from any thread.</p>
 */
final class BeliefView {

    private BeliefView() {
    }

    /**
     * Renders every belief a store holds.
     *
     * @param store the beliefs
     * @return the rendered view
     */
    static String render(BeliefStore store) {
        List<String> lines = new ArrayList<>();
        lines.add("# Beliefs");
        lines.addAll(active(store.byStatus(BeliefStatus.ACTIVE)));
        lines.addAll(open(store.byStatus(BeliefStatus.OPEN)));
        lines.addAll(answered(store.byStatus(BeliefStatus.RESOLVED)));
        lines.addAll(graveyard(store.byStatus(BeliefStatus.REFUTED, BeliefStatus.SUPERSEDED)));
        return String.join(System.lineSeparator(), lines);
    }

    private static List<String> active(List<Belief> active) {
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add("## Active (" + active.size() + ")");
        for (Belief belief : active) {
            lines.add("- " + belief.id() + ": " + belief.text() + evidenceOf(belief) + tagsOf(belief));
        }
        return lines;
    }

    private static List<String> open(List<Belief> open) {
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add("## Open questions (" + open.size() + ")");
        for (Belief belief : open) {
            lines.add("- " + belief.id() + ": " + belief.text() + tagsOf(belief));
        }
        return lines;
    }

    private static List<String> answered(List<Belief> answered) {
        if (answered.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add("## Answered questions (" + answered.size() + ")");
        for (Belief belief : mostRecent(answered, BeliefStore.ANSWERS_SHOWN)) {
            lines.add("- " + belief.id() + ": " + belief.text() + " -> " + belief.answer());
        }
        return lines;
    }

    private static List<String> graveyard(List<Belief> dead) {
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add("## Graveyard (" + dead.size() + "; most recent "
                  + Math.min(BeliefStore.GRAVEYARD_SHOWN, dead.size()) + ")");
        for (Belief belief : mostRecent(dead, BeliefStore.GRAVEYARD_SHOWN)) {
            lines.add("- " + epitaph(belief));
        }
        return lines;
    }

    private static String evidenceOf(Belief belief) {
        List<Integer> indices = belief.evidence();
        if (indices.isEmpty()) {
            return " [NO EVIDENCE]";
        }
        int    shownCount = BeliefStore.EVIDENCE_SHOWN;
        String shown      = indices.subList(0, Math.min(shownCount, indices.size())).stream()
                                   .map(String::valueOf).collect(Collectors.joining(","));
        return " [ev: " + shown + (indices.size() > shownCount ? "..." : "") + "]";
    }

    private static String tagsOf(Belief belief) {
        return belief.tags().isEmpty() ? "" : " #" + String.join(" #", belief.tags());
    }

    private static String epitaph(Belief belief) {
        if (belief.status() == BeliefStatus.REFUTED) {
            return belief.id() + " REFUTED by ledger " + belief.refutedBy() + ": " + belief.text()
                   + " -- " + belief.reason();
        }
        return belief.id() + " superseded by " + belief.supersededBy() + ": " + belief.text();
    }

    private static List<Belief> mostRecent(List<Belief> beliefs, int count) {
        return beliefs.subList(Math.max(0, beliefs.size() - count), beliefs.size());
    }
}
