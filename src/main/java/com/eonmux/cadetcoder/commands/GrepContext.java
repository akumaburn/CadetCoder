package com.eonmux.cadetcoder.commands;

/**
 * How many lines either side of a match are worth showing.
 *
 * <h2>Why a match alone is not an answer</h2>
 *
 * <p>A search returns the line the pattern is on. One line of a method body says nothing about the
 * method, so a caller that finds what it wanted then spends a second read on the file to see what
 * the line is inside of. Every other grep answers this with {@code -A}, {@code -B} and
 * {@code -C}.</p>
 *
 * @param before how many lines before each match to include
 * @param after  how many lines after each match to include
 */
record GrepContext(int before, int after) {

    /** Neither side, which is what a search asks for unless it says otherwise. */
    static final GrepContext NONE = new GrepContext(0, 0);

    GrepContext {
        before = Math.max(0, before);
        after  = Math.max(0, after);
    }

    /**
     * How many lines either side of each match a run asked for.
     *
     * <p>{@code -C} sets both sides, and a side named on its own wins over it, which is how every
     * other grep reads {@code -C 3 -A 1}.</p>
     *
     * @param before the {@code -B} count, or {@code 0} when it was not given
     * @param after  the {@code -A} count, or {@code 0} when it was not given
     * @param around the {@code -C} count, or {@code 0} when it was not given
     * @return the lines wanted on each side
     */
    static GrepContext asked(int before, int after, int around) {
        return new GrepContext(before > 0 ? before : around, after > 0 ? after : around);
    }

    /** Whether any surrounding line is wanted at all. */
    boolean wanted() {
        return before > 0 || after > 0;
    }
}
