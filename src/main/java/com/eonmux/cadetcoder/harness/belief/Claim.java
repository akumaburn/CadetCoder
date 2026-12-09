package com.eonmux.cadetcoder.harness.belief;

import java.util.List;

/**
 * What the agent asks to have written down as true: the claim, the ledger behind it, and what it is
 * about.
 *
 * <p>The wording is stripped and must say something, so a claim that exists is one a later turn can
 * be held to.</p>
 *
 * @param text     the claim, stripped
 * @param evidence the ledger indices behind it, empty when there are none yet
 * @param tags     what it is about
 */
public record Claim(String text, List<Integer> evidence, List<String> tags) {

    /**
     * Checks the wording and copies the lists.
     *
     * @throws IllegalArgumentException if the claim says nothing
     */
    public Claim {
        text = stated(text);
        evidence = List.copyOf(evidence);
        tags = List.copyOf(tags);
    }

    /**
     * The wording of a belief, stripped.
     *
     * @param text what the agent wrote
     * @return the same words without surrounding blanks
     * @throws IllegalArgumentException if there are no words
     */
    static String stated(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("a belief has to say something");
        }
        return text.strip();
    }
}
