package com.eonmux.cadetcoder.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Locale;

/**
 * The rules of a Jupyter notebook's cells, as {@code notebookread} and {@code notebookedit} both
 * apply them: how a cell is named, how its source is stored, and which fields each cell type
 * carries (nbformat 4).
 *
 * <p>Stateless, and so safe to use from any thread.</p>
 */
final class NotebookCells {

    /** Valid Jupyter cell types per the nbformat schema. */
    private static final List<String> VALID_CELL_TYPES = List.of("code", "markdown", "raw");

    private static final String CODE = "code";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private NotebookCells() {
    }

    /**
     * A notebook's cells.
     *
     * @param notebook a notebook's JSON
     * @return its {@code cells} array, or {@code null} when it is not a JSON object or holds no such
     *         array
     */
    static ArrayNode cellsOf(JsonNode notebook) {
        return notebook instanceof ObjectNode && notebook.get("cells") instanceof ArrayNode cells
               ? cells
               : null;
    }

    /**
     * The cell with an id, when it is one a cell's fields can be set on.
     *
     * @param cells the notebook's cells
     * @param id    the id to look for, as {@link #idOf} names cells
     * @return the first cell with that id, or {@code null} when none has it or it is not a JSON
     *         object
     */
    static ObjectNode cellNamed(ArrayNode cells, String id) {
        int index = indexOf(cells, id);
        return index >= 0 && cells.get(index) instanceof ObjectNode cell ? cell : null;
    }

    /**
     * The id a cell is named by.
     *
     * <p>Notebooks older than nbformat 4.5 carry no ids, so a cell without one is named by its
     * position, as {@code cell-1}, {@code cell-2} and so on.</p>
     *
     * @param cell     the cell
     * @param position its 1-based position among the notebook's cells
     * @return the cell's id
     */
    static String idOf(JsonNode cell, int position) {
        return cell.has("id") ? cell.get("id").asText() : "cell-" + position;
    }

    /**
     * Where the cell with an id is.
     *
     * @param cells the notebook's cells
     * @param id    the id to look for, as {@link #idOf} names cells
     * @return the 0-based index of the first cell with that id, or {@code -1} when none has it
     */
    static int indexOf(ArrayNode cells, String id) {
        for (int i = 0; i < cells.size(); i++) {
            if (idOf(cells.get(i), i + 1).equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Where a new cell goes: straight after the named cell, or first when no cell is named.
     *
     * @param cells       the notebook's cells
     * @param afterCellId the cell to insert after; {@code null} or the literal {@code null} names
     *                    none
     * @return the 0-based index to insert at, or {@code -1} when the named cell does not exist
     */
    static int insertionIndex(ArrayNode cells, String afterCellId) {
        if (afterCellId == null || afterCellId.equals("null")) {
            return 0;
        }
        int index = indexOf(cells, afterCellId);
        return index < 0 ? -1 : index + 1;
    }

    /**
     * Whether a cell type is one the notebook format allows.
     *
     * @param type the candidate cell type, in any case; may be {@code null}
     * @return {@code true} if non-null and one of {@code code}, {@code markdown}, {@code raw}
     */
    static boolean isValidType(String type) {
        return type != null && VALID_CELL_TYPES.contains(type.toLowerCase(Locale.ROOT));
    }

    /**
     * A Jupyter {@code source} array built from raw cell text.
     *
     * <p>Each line except the last carries a trailing newline and the final line has none, a
     * carriage return left by CRLF input is stripped, and empty input yields an empty array rather
     * than a spurious blank line.</p>
     *
     * @param source the raw cell source text; may be {@code null} or empty
     * @return the source lines
     */
    static ArrayNode sourceLines(String source) {
        ArrayNode lines = NODES.arrayNode();
        if (source == null || source.isEmpty()) {
            return lines;
        }
        // The -1 limit keeps a trailing empty string, so an explicit trailing newline survives on
        // the line before it.
        String[] split = source.split("\n", -1);
        for (int i = 0; i < split.length - 1; i++) {
            lines.add(withoutCarriageReturn(split[i]) + "\n");
        }
        String last = withoutCarriageReturn(split[split.length - 1]);
        if (!last.isEmpty()) {
            lines.add(last);
        }
        return lines;
    }

    private static String withoutCarriageReturn(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    /**
     * A new cell, with the fields its type carries.
     *
     * @param type   its cell type
     * @param id     its id
     * @param source its raw source text
     * @return the cell
     */
    static ObjectNode newCell(String type, String id, String source) {
        ObjectNode cell = NODES.objectNode();
        cell.put("cell_type", type.toLowerCase(Locale.ROOT));
        cell.put("id", id);
        cell.set("source", sourceLines(source));
        if (CODE.equalsIgnoreCase(type)) {
            cell.putNull("execution_count");
            cell.set("outputs", NODES.arrayNode());
        }
        cell.set("metadata", NODES.objectNode());
        return cell;
    }

    /**
     * Gives a cell new source and, when one is asked for, a new type.
     *
     * @param cell   the cell to change in place
     * @param source its new raw source text
     * @param type   its new cell type, or {@code null} to keep the one it has
     * @return how many source lines it now holds
     */
    static int rewrite(ObjectNode cell, String source, String type) {
        ArrayNode lines = sourceLines(source);
        cell.set("source", lines);
        if (type != null) {
            retype(cell, type);
        }
        return lines.size();
    }

    /**
     * Changes a cell's type, giving it the fields the new type carries and taking away those it
     * does not: a code cell needs {@code execution_count} and {@code outputs}, and on any other
     * cell they are invalid, so stale ones are dropped.
     *
     * @param cell the cell to change in place
     * @param type the new cell type
     */
    static void retype(ObjectNode cell, String type) {
        cell.put("cell_type", type.toLowerCase(Locale.ROOT));
        if (!CODE.equalsIgnoreCase(type)) {
            cell.remove("outputs");
            cell.remove("execution_count");
            return;
        }
        if (!cell.has("execution_count")) {
            cell.putNull("execution_count");
        }
        if (!cell.has("outputs")) {
            cell.set("outputs", NODES.arrayNode());
        }
    }
}
