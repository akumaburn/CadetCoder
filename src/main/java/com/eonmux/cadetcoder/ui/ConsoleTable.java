package com.eonmux.cadetcoder.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Lays out rows of cells as aligned console lines.
 *
 * <p>Every column but the last is padded to its widest cell plus two spaces. The LAST column is
 * not padded: padding it wrote trailing spaces to the end of every row, which a terminal shows as
 * nothing and a copy-paste carries along.</p>
 *
 * <p>Immutable once built, apart from the caller's own row arrays, which it does not copy and must
 * not see changed while it lays them out.</p>
 */
final class ConsoleTable {

    /**
     * The character a table's header separator is drawn with.
     *
     * <p>Not a run of hyphens: a hyphen run is Markdown's thematic break AND its list bullet, so the
     * shell's Markdown renderer replaced the separator with a full-width rule of its own. Nor
     * {@code Glyphs.rule()}, which falls back to hyphens on an ASCII terminal. Both forms here are in
     * {@code OutputLineStyler}'s rule character set, so the separator classifies the same way
     * whichever terminal drew it.</p>
     */
    private static final String RULE = Glyphs.system().isUnicode() ? "─" : "=";

    private final List<String[]> rows;
    private final int[]          widths;

    /**
     * @param rows the rows, which may be none; every row is as long as the first or shorter
     */
    ConsoleTable(List<String[]> rows) {
        this.rows   = List.copyOf(rows);
        this.widths = new int[rows.isEmpty() ? 0 : rows.get(0).length];
        for (String[] row : rows) {
            for (int i = 0; i < row.length; i++) {
                widths[i] = Math.max(widths[i], row[i].length());
            }
        }
    }

    /**
     * The rows as lines, none of them set apart.
     *
     * @return one line per row
     */
    List<String> lines() {
        List<String> out = new ArrayList<>(rows.size());
        for (String[] row : rows) {
            out.add(plainRow(row));
        }
        return out;
    }

    /**
     * The rows as lines, the first set apart as a header and followed by a separator.
     *
     * @param theme the theme the header and the separator are coloured with, or {@code null} for
     *              no colour
     * @return the header line, the separator, then one line per remaining row; none when there
     *         are no rows
     */
    List<String> linesWithHeader(ColorTheme theme) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(rows.size() + 1);
        out.add(headerRow(rows.get(0), theme));
        out.add(separator(theme));
        for (String[] row : rows.subList(1, rows.size())) {
            out.add(plainRow(row));
        }
        return out;
    }

    private String plainRow(String[] row) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < row.length; i++) {
            line.append(cell(row, i));
        }
        return line.toString();
    }

    private String headerRow(String[] row, ColorTheme theme) {
        if (theme == null) {
            return plainRow(row);
        }
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < row.length; i++) {
            line.append(theme.getBold()).append(theme.getHeader()).append(cell(row, i))
                .append(theme.getReset());
        }
        return line.toString();
    }

    private String cell(String[] row, int column) {
        return column == row.length - 1 ? row[column] : padRight(row[column], widths[column] + 2);
    }

    private String separator(ColorTheme theme) {
        StringBuilder rule = new StringBuilder();
        for (int i = 0; i < widths.length; i++) {
            int width = i == widths.length - 1 ? widths[i] : widths[i] + 2;
            rule.append(RULE.repeat(Math.max(0, width)));
        }
        return theme == null ? rule.toString() : theme.getDim() + rule + theme.getReset();
    }

    private static String padRight(String s, int n) {
        return String.format("%-" + n + "s", s);
    }
}
