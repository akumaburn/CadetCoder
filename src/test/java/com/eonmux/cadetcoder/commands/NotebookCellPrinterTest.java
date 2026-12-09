package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How {@code notebookread} shows one cell.
 */
public class NotebookCellPrinterTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    private String printed(String cellJson) throws Exception {
        JsonNode cell = mapper.readTree(cellJson);
        NotebookCellPrinter.print(cell, "c1", 2);
        return output.getAllOutput();
    }

    @Test
    public void aCellIsHeadedByItsPositionIdAndType() throws Exception {
        String shown = printed("{\"cell_type\": \"raw\", \"source\": \"text\"}");

        assertThat(shown).contains("Cell 2 [c1] - raw");
    }

    @Test
    public void aCellWithNoTypeIsHeadedAsUnknown() throws Exception {
        String shown = printed("{\"cell_type\": null}");

        assertThat(shown).contains("Cell 2 [c1] - unknown");
    }

    @Test
    public void markdownSourceIsLabelledMarkdownAndJoinedFromItsLines() throws Exception {
        String shown = printed("{\"cell_type\": \"markdown\", \"source\": [\"# Title\\n\", \"body\"]}");

        assertThat(shown).contains("Markdown:").contains("# Title\nbody");
    }

    @Test
    public void codeSourceIsLabelledCode() throws Exception {
        String shown = printed("{\"cell_type\": \"code\", \"source\": \"x = 1\"}");

        assertThat(shown).contains("Code:").contains("x = 1");
    }

    @Test
    public void emptySourceIsNotLabelled() throws Exception {
        String shown = printed("{\"cell_type\": \"code\", \"source\": []}");

        assertThat(shown).doesNotContain("Code:");
    }

    @Test
    public void aCodeCellShowsItsStreamOutputAndExecutionCount() throws Exception {
        String shown = printed("{\"cell_type\": \"code\", \"source\": \"print(1)\", \"execution_count\": 7,"
                               + " \"outputs\": [{\"output_type\": \"stream\", \"text\": [\"1\\n\"]}]}");

        assertThat(shown).contains("Outputs:").contains("1\n").contains("Execution count: 7");
    }

    @Test
    public void aRichOutputIsShownAsPlainTextWhenItHasSome() throws Exception {
        String shown = printed("{\"cell_type\": \"code\", \"outputs\": [{\"output_type\": \"execute_result\","
                               + " \"data\": {\"text/plain\": \"42\", \"text/html\": \"<b>42</b>\"}}]}");

        assertThat(shown).contains("42").doesNotContain("[HTML Output");
    }

    @Test
    public void richOutputsWithoutPlainTextAreNamedNotShown() throws Exception {
        String shown = printed("{\"cell_type\": \"code\", \"outputs\": ["
                               + "{\"output_type\": \"display_data\", \"data\": {\"text/html\": \"<i>x</i>\"}},"
                               + "{\"output_type\": \"display_data\", \"data\": {\"image/png\": \"iVBOR\"}}]}");

        assertThat(shown).contains("[HTML Output - content omitted]")
                         .contains("[Image Output - PNG]")
                         .doesNotContain("<i>x</i>")
                         .doesNotContain("iVBOR");
    }

    @Test
    public void anErrorOutputShowsItsNameAndValue() throws Exception {
        String shown = printed("{\"cell_type\": \"code\", \"outputs\": [{\"output_type\": \"error\","
                               + " \"ename\": \"ValueError\", \"evalue\": \"bad input\"}]}");

        assertThat(shown).contains("Error:").contains("  ValueError").contains("  bad input");
    }

    @Test
    public void anOutputOfAnUnknownTypeOrNoTypeShowsNothing() throws Exception {
        String shown = printed("{\"cell_type\": \"code\", \"outputs\": ["
                               + "{\"output_type\": \"widget\", \"text\": \"hidden\"},"
                               + "{\"text\": \"untyped\"}]}");

        assertThat(shown).contains("Outputs:").doesNotContain("hidden").doesNotContain("untyped");
    }

    @Test
    public void aMarkdownCellShowsNoOutputs() throws Exception {
        String shown = printed("{\"cell_type\": \"markdown\", \"source\": \"t\", \"execution_count\": 3,"
                               + " \"outputs\": [{\"output_type\": \"stream\", \"text\": \"leftover\"}]}");

        assertThat(shown).doesNotContain("Outputs:")
                         .doesNotContain("leftover")
                         .doesNotContain("Execution count");
    }
}
