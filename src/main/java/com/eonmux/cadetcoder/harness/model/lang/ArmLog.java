package com.eonmux.cadetcoder.harness.model.lang;

import java.util.ArrayList;
import java.util.List;

/**
 * The arms a model states, in the order they are read, each with the line it is written on.
 *
 * <p>Coverage is only meaningful if the set of rules a model states is fixed before it runs, so the
 * arms are named here, once, as the parser meets them; the interpreter marks the same names.</p>
 */
final class ArmLog {

    private final String[]  sourceLines;
    private final List<Arm> arms = new ArrayList<>();

    /**
     * @param sourceLines the model's source, one entry per line, for the snippet each arm shows
     */
    ArmLog(String[] sourceLines) {
        this.sourceLines = sourceLines.clone();
    }

    /**
     * Records one arm.
     *
     * @param id     its name, as the interpreter marks it
     * @param kind   what sort of construct it belongs to
     * @param at     where the construct starts
     */
    void add(String id, String kind, Token at) {
        add(id, kind, at.line(), at.column());
    }

    /**
     * Records the two arms of a choice: {@code id/T} for the way taken when it holds and
     * {@code id/F} for the other.
     *
     * @param id   the choice's name
     * @param kind what sort of construct it is
     * @param at   where the construct starts
     */
    void branches(String id, String kind, Token at) {
        branches(id, kind, at.line(), at.column());
    }

    /**
     * Records the two arms of a choice written as an expression.
     *
     * @param id   the choice's name
     * @param kind what sort of construct it is
     * @param at   the expression the choice is made on, which is where it starts
     */
    void branches(String id, String kind, Expr at) {
        branches(id, kind, at.line(), at.column());
    }

    /** Every arm recorded so far, in the order they were read. */
    List<Arm> all() {
        return List.copyOf(arms);
    }

    private void branches(String id, String kind, int line, int column) {
        add(id + "/T", kind, line, column);
        add(id + "/F", kind, line, column);
    }

    private void add(String id, String kind, int line, int column) {
        String snippet = line >= 1 && line <= sourceLines.length
                         ? sourceLines[line - 1].trim() : "";
        arms.add(new Arm(id, kind, line, column, snippet));
    }
}
