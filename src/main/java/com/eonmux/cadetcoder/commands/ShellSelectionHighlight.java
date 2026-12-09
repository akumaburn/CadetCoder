package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.TextSelectionModel;
import com.eonmux.cadetcoder.ui.TuiTheme;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;

import java.util.List;
import java.util.Optional;

/**
 * Shows a drag selection over the live transcript, by restyling the cells it covers.
 *
 * <p>Read against the scroll the frame was just drawn at, which is what the console view recorded
 * when the draw settled it, so the cells restyled are the cells the selection was made over.</p>
 *
 * <p>Runs on the render thread; it keeps nothing between frames.</p>
 */
final class ShellSelectionHighlight {

    private final ShellConsoleView console;

    /**
     * @param console what the last frame drew, and where it was scrolled to
     */
    ShellSelectionHighlight(ShellConsoleView console) {
        this.console = console;
    }

    /**
     * Restyles the selected cells of the live transcript.
     *
     * @param frame     the frame the transcript was just drawn into
     * @param textArea  where the transcript's text is
     * @param theme     the active theme, for the selection's colours
     * @param selection the selection, or {@code null} when there is none
     */
    void paint(Frame frame, Rect textArea, TuiTheme theme, TextSelectionModel selection) {
        if (selection == null || !selection.isActive() || selection.isEmptySelection()) {
            return;
        }
        Buffer buf = frame.buffer();
        if (buf == null) {
            return;
        }
        Style        selStyle = ShellWidgets.nonNull(theme == null ? null : theme.getTextSelected());
        int          scroll   = console.scroll();
        List<String> doc      = console.documentLines();
        for (int i = 0; i < textArea.height(); i++) {
            int row    = i;
            int docRow = scroll + i;
            selection.spanForRow(docRow, rowText(doc, docRow).length())
                     .flatMap(span -> selectedCells(textArea, row, span))
                     .ifPresent(cells -> buf.setStyle(cells, selStyle));
        }
    }

    /** The raw text of a document row, or empty past either end of the document. */
    private static String rowText(List<String> doc, int docRow) {
        return docRow >= 0 && docRow < doc.size() ? doc.get(docRow) : "";
    }

    /**
     * The cells of one row of the text area that a selection covers.
     *
     * @return the cells, or nothing when the span falls outside the text area
     */
    private static Optional<Rect> selectedCells(Rect textArea, int row, TextSelectionModel.Span span) {
        int left  = textArea.left();
        int right = left + textArea.width();
        int x0    = Math.max(left, left + span.from());
        int x1    = Math.min(right, left + span.to());
        int w     = x1 - x0;
        return w > 0 ? Optional.of(new Rect(x0, textArea.top() + row, w, 1)) : Optional.empty();
    }
}
