package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Prints one Jupyter notebook cell for {@code notebookread}: its heading, its source, and for a
 * code cell the outputs and execution count it was saved with.
 *
 * <p>What the cell holds goes through {@link ProgramOutput}, so it is shown at every verbosity;
 * the labels around it go through {@link UnifiedOutput}.</p>
 *
 * <p>Stateless, and so safe to use from any thread.</p>
 */
final class NotebookCellPrinter {

    private NotebookCellPrinter() {
    }

    /**
     * Prints a cell, followed by an empty line.
     *
     * @param cell     the cell
     * @param id       the id it is named by
     * @param position its 1-based position among the notebook's cells
     */
    static void print(JsonNode cell, String id, int position) {
        JsonNode typeNode = cell.get("cell_type");
        String   cellType = typeNode != null && !typeNode.isNull() ? typeNode.asText() : "unknown";

        OutputFormatter.printSubheader(String.format("Cell %d [%s] - %s", position, id, cellType));
        printSource(cell.get("source"), cellType);
        if ("code".equals(cellType)) {
            printOutputs(cell.get("outputs"));
            printExecutionCount(cell.get("execution_count"));
        }
        UnifiedOutput.println();
    }

    private static void printSource(JsonNode source, String cellType) {
        if (source == null) {
            return;
        }
        String text = textOf(source);
        if (text.isEmpty()) {
            return;
        }
        UnifiedOutput.println("markdown".equals(cellType) ? "Markdown:" : "Code:");
        ProgramOutput.println(text);
    }

    private static void printOutputs(JsonNode outputs) {
        if (outputs == null || !outputs.isArray() || outputs.isEmpty()) {
            return;
        }
        UnifiedOutput.println("\nOutputs:");
        for (JsonNode output : outputs) {
            printOutput(output);
        }
    }

    private static void printExecutionCount(JsonNode count) {
        if (count != null && !count.isNull()) {
            UnifiedOutput.println("Execution count: " + count.asInt());
        }
    }

    /** Prints one output; an output of a type not listed here is not shown. */
    private static void printOutput(JsonNode output) {
        JsonNode typeNode = output.get("output_type");
        if (typeNode == null || typeNode.isNull()) {
            return;
        }
        switch (typeNode.asText()) {
            case "stream" -> printStream(output.get("text"));
            case "execute_result", "display_data" -> printData(output.get("data"));
            case "error" -> printError(output);
            default -> {
                // Any other output type has nothing a terminal can show.
            }
        }
    }

    private static void printStream(JsonNode text) {
        if (text != null) {
            ProgramOutput.print(textOf(text));
        }
    }

    /** Prints a rich output, preferring its plain-text form and naming the forms it cannot show. */
    private static void printData(JsonNode data) {
        if (data == null) {
            return;
        }
        if (data.has("text/plain")) {
            ProgramOutput.println(textOf(data.get("text/plain")));
        } else if (data.has("text/html")) {
            UnifiedOutput.println("[HTML Output - content omitted]");
        } else if (data.has("image/png")) {
            UnifiedOutput.println("[Image Output - PNG]");
        }
    }

    private static void printError(JsonNode output) {
        UnifiedOutput.println("Error:");
        if (output.has("ename")) {
            UnifiedOutput.println("  " + output.get("ename").asText());
        }
        if (output.has("evalue")) {
            UnifiedOutput.println("  " + output.get("evalue").asText());
        }
    }

    /** The text a notebook field holds, whether stored as one string or as a list of lines. */
    private static String textOf(JsonNode node) {
        if (node.isTextual()) {
            return node.asText();
        }
        if (!node.isArray()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode item : node) {
            text.append(item.asText());
        }
        return text.toString();
    }
}
