package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.logging.LogConsole;

/**
 * The loggers' console, drawn as every other line the user sees.
 *
 * <p>A logged error or warning goes through {@link ThemedOutputFormatter}, so it is themed and
 * classified like the rest. A verbose trace line goes through {@link UnifiedOutput}, so a worker's
 * trace is collected with the rest of that worker's output, and carries a marker from the shared
 * glyph set, so {@code OutputLineStyler} colours it like every other line rather than letting it
 * fall through as body text.</p>
 *
 * <p>Stateless, and so thread-safe.</p>
 */
public final class ThemedLogConsole implements LogConsole {

    /** The shared marker vocabulary, so a trace line looks like every other line. */
    private static final Glyphs GLYPHS = Glyphs.system();

    /**
     * How far a line that carries no marker of its own is set in.
     *
     * <p>Two columns, so a detail reads as a continuation of the entry above it whichever form
     * that entry took. A marked entry's own text starts further right on an ASCII terminal, where
     * the markers are bracketed words; lining up with that exactly would set details three to six
     * columns in and make the trace look like a hierarchy it does not have.</p>
     */
    private static final String DETAIL_INDENT = "  ";

    @Override
    public void error(String line) {
        ThemedOutputFormatter.printErrorLine(line);
    }

    @Override
    public void warning(String line) {
        ThemedOutputFormatter.printWarningLine(line);
    }

    @Override
    public void trace(String message, Mark mark) {
        String marker = switch (mark) {
            case SUCCESS -> GLYPHS.successMarker();
            case WARNING -> GLYPHS.warningMarker();
            case ERROR   -> GLYPHS.errorMarker();
            case NONE    -> "";
        };
        String line = marker.isEmpty() ? DETAIL_INDENT + message : marker + " " + message;
        if (mark == Mark.ERROR) {
            UnifiedOutput.printlnErr(line);
        } else {
            UnifiedOutput.println(line);
        }
    }

    @Override
    public boolean isInteractiveShell() {
        return OutputRouter.getInstance().isRouting();
    }
}
