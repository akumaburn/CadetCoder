package com.eonmux.cadetcoder.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rules of a notebook's cells that {@code notebookread} and {@code notebookedit} share.
 */
public class NotebookCellsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private ArrayNode cells(String json) throws Exception {
        return (ArrayNode) mapper.readTree(json);
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    public void aCellIsNamedByItsId() throws Exception {
        JsonNode cell = mapper.readTree("{\"id\": \"abc\"}");

        assertThat(NotebookCells.idOf(cell, 3)).isEqualTo("abc");
    }

    @Test
    public void aCellWithoutAnIdIsNamedByItsPosition() throws Exception {
        JsonNode cell = mapper.readTree("{\"cell_type\": \"code\"}");

        assertThat(NotebookCells.idOf(cell, 3)).isEqualTo("cell-3");
    }

    @Test
    public void indexOfFindsACellByIdOrByPosition() throws Exception {
        ArrayNode cells = cells("[{\"id\": \"a\"}, {}, {\"id\": \"c\"}]");

        assertThat(NotebookCells.indexOf(cells, "c")).isEqualTo(2);
        assertThat(NotebookCells.indexOf(cells, "cell-2")).isEqualTo(1);
    }

    @Test
    public void indexOfAnIdNoCellHasIsMinusOne() throws Exception {
        assertThat(NotebookCells.indexOf(cells("[{\"id\": \"a\"}]"), "b")).isEqualTo(-1);
    }

    @Test
    public void aNewCellGoesStraightAfterTheNamedOne() throws Exception {
        ArrayNode cells = cells("[{\"id\": \"a\"}, {\"id\": \"b\"}]");

        assertThat(NotebookCells.insertionIndex(cells, "a")).isEqualTo(1);
    }

    @Test
    public void aNewCellGoesFirstWhenNoCellIsNamed() throws Exception {
        ArrayNode cells = cells("[{\"id\": \"a\"}]");

        assertThat(NotebookCells.insertionIndex(cells, null)).isZero();
        assertThat(NotebookCells.insertionIndex(cells, "null")).isZero();
    }

    @Test
    public void aNewCellAfterACellThatIsNotThereHasNowhereToGo() throws Exception {
        assertThat(NotebookCells.insertionIndex(cells("[{\"id\": \"a\"}]"), "z")).isEqualTo(-1);
    }

    @Test
    public void onlyTheThreeNotebookCellTypesAreValidInAnyCase() {
        assertThat(NotebookCells.isValidType("code")).isTrue();
        assertThat(NotebookCells.isValidType("Markdown")).isTrue();
        assertThat(NotebookCells.isValidType("RAW")).isTrue();
        assertThat(NotebookCells.isValidType("weird")).isFalse();
        assertThat(NotebookCells.isValidType(null)).isFalse();
    }

    @Test
    public void everySourceLineButTheLastEndsInANewline() {
        ArrayNode lines = NotebookCells.sourceLines("one\ntwo\nthree");

        assertThat(lines.toString()).isEqualTo("[\"one\\n\",\"two\\n\",\"three\"]");
    }

    @Test
    public void carriageReturnsAreStrippedFromSourceLines() {
        ArrayNode lines = NotebookCells.sourceLines("one\r\ntwo\r");

        assertThat(lines.toString()).isEqualTo("[\"one\\n\",\"two\"]");
    }

    @Test
    public void aTrailingNewlineAddsNoBlankLine() {
        ArrayNode lines = NotebookCells.sourceLines("one\n");

        assertThat(lines.toString()).isEqualTo("[\"one\\n\"]");
    }

    @Test
    public void emptySourceHasNoLines() {
        assertThat(NotebookCells.sourceLines("")).isEmpty();
        assertThat(NotebookCells.sourceLines(null)).isEmpty();
    }

    @Test
    public void aNewCodeCellCarriesAnExecutionCountAndOutputs() {
        ObjectNode cell = NotebookCells.newCell("CODE", "id-1", "x = 1");

        assertThat(fieldNames(cell))
                .containsExactly("cell_type", "id", "source", "execution_count", "outputs", "metadata");
        assertThat(cell.get("cell_type").asText()).isEqualTo("code");
        assertThat(cell.get("execution_count").isNull()).isTrue();
        assertThat(cell.get("outputs")).isEmpty();
    }

    @Test
    public void aNewMarkdownCellCarriesNoCodeFields() {
        ObjectNode cell = NotebookCells.newCell("markdown", "id-2", "# Title");

        assertThat(fieldNames(cell)).containsExactly("cell_type", "id", "source", "metadata");
    }

    @Test
    public void retypingToCodeAddsTheCodeFieldsItLacks() throws Exception {
        ObjectNode cell = (ObjectNode) mapper.readTree("{\"cell_type\": \"markdown\", \"source\": []}");

        NotebookCells.retype(cell, "Code");

        assertThat(cell.get("cell_type").asText()).isEqualTo("code");
        assertThat(cell.has("execution_count")).isTrue();
        assertThat(cell.get("outputs").isArray()).isTrue();
    }

    @Test
    public void retypingToCodeKeepsTheOutputsACellAlreadyHas() throws Exception {
        ObjectNode cell = (ObjectNode) mapper.readTree(
                "{\"cell_type\": \"code\", \"execution_count\": 4, \"outputs\": [{\"x\": 1}]}");

        NotebookCells.retype(cell, "code");

        assertThat(cell.get("execution_count").asInt()).isEqualTo(4);
        assertThat(cell.get("outputs")).hasSize(1);
    }

    @Test
    public void retypingAwayFromCodeDropsTheCodeFields() throws Exception {
        ObjectNode cell = (ObjectNode) mapper.readTree(
                "{\"cell_type\": \"code\", \"execution_count\": 1, \"outputs\": []}");

        NotebookCells.retype(cell, "markdown");

        assertThat(fieldNames(cell)).containsExactly("cell_type");
        assertThat(cell.get("cell_type").asText()).isEqualTo("markdown");
    }

    @Test
    public void rewritingACellReplacesItsSourceAndKeepsItsTypeWhenNoneIsAsked() throws Exception {
        ObjectNode cell = (ObjectNode) mapper.readTree(
                "{\"cell_type\": \"code\", \"source\": [\"old\"], \"outputs\": []}");

        int lines = NotebookCells.rewrite(cell, "a\nb", null);

        assertThat(lines).isEqualTo(2);
        assertThat(cell.get("source").toString()).isEqualTo("[\"a\\n\",\"b\"]");
        assertThat(cell.get("cell_type").asText()).isEqualTo("code");
        assertThat(cell.has("outputs")).isTrue();
    }

    @Test
    public void rewritingACellWithATypeRetypesIt() throws Exception {
        ObjectNode cell = (ObjectNode) mapper.readTree(
                "{\"cell_type\": \"code\", \"source\": [], \"outputs\": []}");

        NotebookCells.rewrite(cell, "text", "raw");

        assertThat(cell.get("cell_type").asText()).isEqualTo("raw");
        assertThat(cell.has("outputs")).isFalse();
    }

    @Test
    public void theCellsOfANotebookAreItsCellsArray() throws Exception {
        JsonNode notebook = mapper.readTree("{\"cells\": [{\"id\": \"a\"}]}");

        assertThat(NotebookCells.cellsOf(notebook)).hasSize(1);
    }

    @Test
    public void jsonThatIsNotANotebookHasNoCells() throws Exception {
        assertThat(NotebookCells.cellsOf(mapper.readTree("[{\"cells\": []}]"))).isNull();
        assertThat(NotebookCells.cellsOf(mapper.readTree("{\"cells\": {}}"))).isNull();
        assertThat(NotebookCells.cellsOf(mapper.readTree("{\"cells\": null}"))).isNull();
        assertThat(NotebookCells.cellsOf(mapper.readTree("{}"))).isNull();
        assertThat(NotebookCells.cellsOf(mapper.readTree(""))).isNull();
    }

    @Test
    public void aCellNamedByItsIdIsFound() throws Exception {
        ArrayNode cells = cells("[{\"id\": \"a\"}, {\"id\": \"b\"}]");

        assertThat(NotebookCells.cellNamed(cells, "b")).isSameAs(cells.get(1));
    }

    @Test
    public void aCellThatIsNotAJsonObjectCannotBeEdited() throws Exception {
        ArrayNode cells = cells("[\"not a cell\"]");

        assertThat(NotebookCells.cellNamed(cells, "cell-1")).isNull();
        assertThat(NotebookCells.cellNamed(cells, "missing")).isNull();
    }
}
