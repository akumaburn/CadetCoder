package com.eonmux.cadetcoder.harness.fit;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every conjunction of atoms the budget allows, grouped by which examples it covers.
 *
 * <h2>Why extensions rather than formulas</h2>
 *
 * <p>Two predicates that cover the same examples are the same predicate as far as this data goes.
 * Grouping by the covered set therefore does three jobs at once: it scores each group once instead
 * of once per formula, it makes "indistinguishable on this data" an exact test rather than a
 * heuristic, and it stops the result from listing a hundred restatements of one answer.</p>
 *
 * <h2>Why a longer conjunction with nothing new to say is dropped</h2>
 *
 * <p>Adding an atom that is already implied covers exactly the same examples, so every predicate
 * has an unbounded number of longer forms. A conjunction is kept only when no strictly shorter one
 * already found covers the same examples, which leaves the shortest statement of each distinct
 * predicate and the genuinely different formulations of the same length beside it.</p>
 */
final class Conjunctions {

    /** How many equivalent formulations are kept for one candidate. */
    private static final int EQUIVALENTS_KEPT = 8;

    /** The candidates, best first, and whether the search ran out of budget before finishing. */
    record Found(List<Candidate> candidates, boolean gaveUp) {
    }

    private Conjunctions() {
    }

    /**
     * Searches the conjunctions.
     *
     * @param atoms    what conjunctions are built from
     * @param examples what they are scored against
     * @param limits   how far the search may go
     * @return what it found
     */
    static Found search(List<Atom> atoms, List<Example> examples, FitLimits limits) {
        return new Search(atoms, examples, limits).run();
    }

    /** One search, from the narrowest conjunctions to the widest the budget allows. */
    private static final class Search {

        private final List<Atom>   atoms;
        private final int          size;
        private final BitSet       positives;
        private final List<BitSet> extensions;
        private final FitLimits    limits;

        // Keys are freshly built and never touched again, which is what lets a mutable BitSet be
        // one: a key that could change would take its entry out of reach of the map that holds it.
        private final Map<BitSet, List<int[]>> byExtension = new LinkedHashMap<>();

        /** The selection of atoms being tried, as ascending indices. */
        private int[] pick;

        Search(List<Atom> atoms, List<Example> examples, FitLimits limits) {
            this.atoms      = atoms;
            this.size       = examples.size();
            this.positives  = positives(examples);
            this.extensions = extensions(atoms, examples, size);
            this.limits     = limits;
        }

        Found run() {
            long    tested = 0;
            boolean gaveUp = false;
            for (int width = 1; width <= limits.maxAtoms() && width <= atoms.size() && !gaveUp;
                 width++) {
                pick = firstPick(width);
                do {
                    if (++tested > limits.maxCombinations()) {
                        gaveUp = true;
                        break;
                    }
                    consider();
                } while (advance());
            }
            return new Found(ranked(byExtension, positives, size, atoms), gaveUp);
        }

        /** Files the current selection under the examples it covers, unless it adds nothing. */
        private void consider() {
            BitSet covered = (BitSet) extensions.get(pick[0]).clone();
            for (int i = 1; i < pick.length; i++) {
                covered.and(extensions.get(pick[i]));
            }
            if (!covered.intersects(positives)) {
                return;
            }
            List<int[]> already = byExtension.get(covered);
            if (already == null) {
                List<int[]> first = new ArrayList<>();
                first.add(pick.clone());
                byExtension.put(covered, first);
                return;
            }
            for (int[] shorter : already) {
                if (inside(shorter, pick)) {
                    return;
                }
            }
            already.add(pick.clone());
        }

        /** Steps the selection to the next one, or reports that there is no next one. */
        private boolean advance() {
            int width = pick.length;
            int at    = width - 1;
            while (at >= 0 && pick[at] == atoms.size() - width + at) {
                at--;
            }
            if (at < 0) {
                return false;
            }
            pick[at]++;
            for (int i = at + 1; i < width; i++) {
                pick[i] = pick[i - 1] + 1;
            }
            return true;
        }
    }

    /** Which examples are labelled true. */
    private static BitSet positives(List<Example> examples) {
        BitSet positives = new BitSet(examples.size());
        for (int i = 0; i < examples.size(); i++) {
            if (examples.get(i).label()) {
                positives.set(i);
            }
        }
        return positives;
    }

    /** The first ascending selection of a width: the first atoms, in order. */
    private static int[] firstPick(int width) {
        int[] pick = new int[width];
        for (int i = 0; i < width; i++) {
            pick[i] = i;
        }
        return pick;
    }

    private static List<BitSet> extensions(List<Atom> atoms, List<Example> examples, int size) {
        List<BitSet> extensions = new ArrayList<>();
        for (Atom atom : atoms) {
            BitSet covered = new BitSet(size);
            for (int i = 0; i < size; i++) {
                if (atom.holds(examples.get(i).features())) {
                    covered.set(i);
                }
            }
            extensions.add(covered);
        }
        return extensions;
    }

    /** Whether one ascending selection is a strictly smaller part of another. */
    private static boolean inside(int[] part, int[] whole) {
        if (part.length >= whole.length) {
            return false;
        }
        int at = 0;
        for (int index : whole) {
            if (at < part.length && part[at] == index) {
                at++;
            }
        }
        return at == part.length;
    }

    private static List<Candidate> ranked(Map<BitSet, List<int[]>> byExtension, BitSet positives,
                                          int size, List<Atom> atoms) {
        List<Candidate> candidates = new ArrayList<>();
        for (Map.Entry<BitSet, List<int[]>> entry : byExtension.entrySet()) {
            candidates.add(candidate(entry, positives, size, atoms));
        }
        candidates.sort(Comparator.comparingInt(Candidate::mistakes)
                                  .thenComparingInt(candidate -> candidate.atoms().size())
                                  .thenComparingInt(candidate -> -candidate.truePositives())
                                  .thenComparing(Candidate::predicate));
        return candidates;
    }

    /**
     * One extension as a candidate: its shortest form, scored, with the forms that cover the same
     * examples named beside it.
     */
    private static Candidate candidate(Map.Entry<BitSet, List<int[]>> extension, BitSet positives,
                                       int size, List<Atom> atoms) {
        BitSet covered = extension.getKey();
        BitSet right = (BitSet) covered.clone();
        right.and(positives);
        int truePositives  = right.cardinality();
        int falsePositives = covered.cardinality() - truePositives;
        int falseNegatives = positives.cardinality() - truePositives;
        int trueNegatives  = size - truePositives - falsePositives - falseNegatives;

        List<int[]> forms = new ArrayList<>(extension.getValue());
        forms.sort(Comparator.<int[]>comparingInt(form -> form.length)
                             .thenComparing(form -> Candidate.predicateOf(chosen(form, atoms))));
        List<String> equivalents = new ArrayList<>();
        for (int i = 1; i < forms.size() && equivalents.size() < EQUIVALENTS_KEPT; i++) {
            equivalents.add(Candidate.predicateOf(chosen(forms.get(i), atoms)));
        }
        return new Candidate(chosen(forms.get(0), atoms), truePositives, falsePositives,
                             falseNegatives, trueNegatives, equivalents, forms.size() - 1);
    }

    private static List<Atom> chosen(int[] pick, List<Atom> atoms) {
        List<Atom> conjunction = new ArrayList<>();
        for (int index : pick) {
            conjunction.add(atoms.get(index));
        }
        return conjunction;
    }
}
