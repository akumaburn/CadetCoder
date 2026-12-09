package com.eonmux.cadetcoder.ai.parsing;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * An ordered table of answers, each with the words that cue it in a piece of text.
 *
 * <p>The order is the precedence: text that cues two answers gets the one listed first. Immutable,
 * so one table may be shared by every thread that reads text.</p>
 */
final class CueTable {

    private final List<Map.Entry<String, List<String>>> rows;

    private CueTable(List<Map.Entry<String, List<String>>> rows) {
        this.rows = List.copyOf(rows);
    }

    /**
     * @param rows each answer with its cues, in order of precedence
     * @return the table
     */
    static CueTable of(List<Map.Entry<String, List<String>>> rows) {
        return new CueTable(rows);
    }

    /**
     * The first answer one of whose cues the text contains.
     *
     * @param text the text, in the case the cues are written in
     * @return the answer, empty when the text contains no cue
     */
    Optional<String> firstCuedIn(String text) {
        return rows.stream()
            .filter(row -> row.getValue().stream().anyMatch(text::contains))
            .map(Map.Entry::getKey)
            .findFirst();
    }
}
