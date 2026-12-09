package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Style;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders a block of (ANSI-stripped) text as styled TamboUI {@link Line}s, applying a pragmatic
 * subset of Markdown so AI responses and tool output read richly in the interactive shell:
 *
 * <ul>
 *   <li><b>Headings</b> {@code #}/{@code ##}/{@code ###} — emphasised, accent-coloured.</li>
 *   <li><b>Fenced code blocks</b> ` ``` ` — set apart by blank lines under a dim language label,
 *       content shown verbatim (no inline parsing), hard-wrapped so nothing is lost.</li>
 *   <li><b>Inline</b> {@code **bold**}, {@code *italic*}, {@code `code`} and {@code [text](url)}
 *       links (emitted as OSC-8 terminal hyperlinks); see {@link InlineMarkdown}.</li>
 *   <li><b>Lists</b> ({@code -}/{@code *}/{@code +} and {@code 1.}) with a bullet glyph and hanging
 *       indent, and <b>horizontal rules</b> ({@code ---}).</li>
 * </ul>
 *
 * <p>Lines that the CLI's own {@link ThemedOutputFormatter} produced (recognised by
 * {@link OutputLineStyler} markers -- either vocabulary: {@code ✓ ⚠ ✗ ℹ ▎ ▸} or the bracketed
 * fallbacks {@code [OK] [WARN] [ERR] [i] === … === -- … --}) are kept
 * on their semantic colour rather than reinterpreted as Markdown, so structured tool output is
 * unchanged. Lines between the markers of {@link ProgramOutput} are what a program printed, and
 * none of them is read as Markdown. Glyphs degrade to ASCII via {@link Glyphs}. The renderer is
 * pure and side-effect free, and safe to share between threads.</p>
 */
public final class MarkdownRenderer {

    private static final Pattern ORDERED_ITEM = Pattern.compile("^(\\s*)(\\d{1,9})[.)]\\s+(.*)$");
    private static final Pattern UNORDERED_ITEM = Pattern.compile("^(\\s*)[-*+]\\s+(.*)$");
    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$");

    private final TuiTheme       theme;
    private final Glyphs         glyphs;
    private final MarkdownStyles styles;
    private final InlineMarkdown inline;

    public MarkdownRenderer(TuiTheme theme, Glyphs glyphs) {
        this.theme  = theme;
        this.glyphs = glyphs == null ? Glyphs.ASCII : glyphs;
        this.styles = new MarkdownStyles(theme);
        this.inline = new InlineMarkdown(styles);
    }

    /** Render {@code rawLines} as styled, width-wrapped {@link Line}s. */
    public List<Line> render(List<String> rawLines, int width) {
        if (rawLines == null || width <= 0) {
            return new ArrayList<>();
        }
        return new RenderPass(rawLines, width).run();
    }

    private static boolean isFence(String stripped) {
        return stripped.startsWith("```") || stripped.startsWith("~~~");
    }

    /**
     * Whether a line is a Markdown thematic break: three or more of one of {@code - * _}.
     *
     * <p>A break is drawn as an empty line. A break is separation, and separation is what an empty
     * line already is. Drawing a rule for it puts characters into every copied transcript that carry
     * no meaning once the text leaves the terminal.</p>
     */
    private static boolean isThematicBreak(String stripped) {
        String t = stripped.replace(" ", "");
        if (t.length() < 3) {
            return false;
        }
        char c = t.charAt(0);
        if (c != '-' && c != '*' && c != '_') {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) != c) {
                return false;
            }
        }
        return true;
    }

    private static String clip(String s, int width) {
        return s.length() <= width ? s : s.substring(0, Math.max(0, width));
    }

    /** One rendering of one list of lines, at one width. */
    private final class RenderPass {
        private final List<String> rawLines;
        private final int          width;
        private final int          prose;
        private final List<Line>   out = new ArrayList<>();

        RenderPass(List<String> rawLines, int width) {
            this.rawLines = rawLines;
            this.width    = width;
            // Prose is set to a readable measure; a code block keeps the full width. See
            // ProseMeasure for why, and for what the distinction is between the two.
            this.prose    = ProseMeasure.fit(width);
        }

        List<Line> run() {
            int i = 0;
            while (i < rawLines.size()) {
                i = block(i);
            }
            return out;
        }

        /** Renders the block starting at line {@code i}; returns the index of the line after it. */
        private int block(int i) {
            String raw = rawLines.get(i);
            // What a program printed is shown as it was printed. See ProgramOutput.
            if (ProgramOutput.opens(raw)) {
                return programOutput(i + 1);
            }
            if (ProgramOutput.closes(raw)) {
                return i + 1;
            }
            String line = raw == null ? "" : raw;
            if (isFence(line.stripLeading())) {
                return codeBlock(i);
            }
            singleLine(line);
            return i + 1;
        }

        private void singleLine(String raw) {
            String                stripped = raw.stripLeading();
            OutputLineStyler.Kind kind     = OutputLineStyler.classify(raw);
            if (kind != OutputLineStyler.Kind.NORMAL) {
                // The CLI's own structured/semantic lines are kept exactly as they were printed.
                marked(raw, kind);
                return;
            }
            if (isThematicBreak(stripped)) {
                out.add(Line.empty());
                return;
            }
            Matcher heading = HEADING.matcher(stripped);
            if (heading.matches()) {
                heading(heading.group(1).length(), heading.group(2));
                return;
            }
            if (listItem(raw)) {
                return;
            }
            if (stripped.isEmpty()) {
                out.add(Line.empty());
                return;
            }
            paragraph(raw);
        }

        private void marked(String raw, OutputLineStyler.Kind kind) {
            Style style = OutputLineStyler.styleFor(kind, theme);
            for (String frag : PlainLineWrap.wrapMarked(raw, prose)) {
                out.add(Line.styled(frag, style));
            }
        }

        /**
         * Renders a fenced code block, up to its closing fence, the end of the lines, or the start
         * of program output.
         *
         * <p>The language goes, dim, on its own line. Rules flanking it would delimit the block on
         * screen and then travel into anything copied out of it; a blank line above and below
         * separates it just as clearly and copies as nothing. There is no per-line gutter either:
         * marking every code row with "│ " puts two characters in front of every line of code
         * anyone copies out of the transcript. A block left open ends where program output begins,
         * so the markers are read as markers and never shown as code.</p>
         *
         * @return the index of the first line after the block
         */
        private int codeBlock(int start) {
            String fence = rawLines.get(start).stripLeading();
            String lang  = fence.length() > 3 ? fence.substring(3).trim() : "";
            out.add(Line.empty());
            out.add(Line.styled(clip(lang.isEmpty() ? "code" : lang, width), styles.dim()));
            int i = start + 1;
            while (i < rawLines.size() && isCode(rawLines.get(i))) {
                for (String frag : PlainLineWrap.hardWrap(PlainLineWrap.expandTabs(rawLines.get(i)),
                                                          Math.max(1, width))) {
                    out.add(Line.styled(frag, styles.code()));
                }
                i++;
            }
            if (i < rawLines.size() && !ProgramOutput.isMarker(rawLines.get(i))) {
                i++; // consume the closing fence
            }
            out.add(Line.empty());
            return i;
        }

        private boolean isCode(String line) {
            return !isFence(line.stripLeading()) && !ProgramOutput.isMarker(line);
        }

        /**
         * Renders a run of program output, up to its closing marker or the end of the lines.
         *
         * <p>Nothing in the run is read as Markdown. A line that carries one of the tool's own
         * markers keeps its style, as it does outside the run. Every other line keeps its text
         * exactly, wrapped at the full width like a line of code, so no character of it is lost or
         * moved.</p>
         *
         * @return the index of the first line after the run
         */
        private int programOutput(int start) {
            int i = start;
            while (i < rawLines.size() && !ProgramOutput.closes(rawLines.get(i))) {
                String                raw  = rawLines.get(i) == null ? "" : rawLines.get(i);
                OutputLineStyler.Kind kind = OutputLineStyler.classify(raw);
                if (kind == OutputLineStyler.Kind.NORMAL) {
                    for (String frag : PlainLineWrap.hardWrap(PlainLineWrap.expandTabs(raw),
                                                              Math.max(1, width))) {
                        out.add(Line.styled(frag, styles.normal()));
                    }
                } else {
                    marked(raw, kind);
                }
                i++;
            }
            return i < rawLines.size() ? i + 1 : i;
        }

        /**
         * Renders a heading, emphasised wholesale: inline markers inside it are stripped to text.
         *
         * <p>The bar goes on EVERY level. Withheld from level 1 alone, a model's "# Title" would sit
         * flush at column 0 while its subordinate "## Section" is indented behind a bar -- the
         * opposite of the nesting it is meant to show. It is also
         * the marker printHeader puts on every header the CLI itself emits.</p>
         */
        private void heading(int level, String content) {
            Style      style  = styles.heading(level);
            String     prefix = glyphs.isUnicode() ? "▎ " : "";
            List<Span> first  = new ArrayList<>();
            if (!prefix.isEmpty()) {
                first.add(Span.styled(prefix, style));
            }
            List<StyledRun> runs = new ArrayList<>();
            for (StyledRun run : inline.parse(content)) {
                runs.add(run.restyled(style));
            }
            emit(runs, first, prefix.isEmpty() ? "" : "  ");
        }

        /** Renders the line as a list item when it is one; returns whether it was. */
        private boolean listItem(String raw) {
            Matcher unordered = UNORDERED_ITEM.matcher(raw);
            if (unordered.matches()) {
                listItem(unordered.group(1), glyphs.bullet() + " ", unordered.group(2));
                return true;
            }
            Matcher ordered = ORDERED_ITEM.matcher(raw);
            if (ordered.matches()) {
                listItem(ordered.group(1), ordered.group(2) + ". ", ordered.group(3));
                return true;
            }
            return false;
        }

        private void listItem(String indent, String marker, String content) {
            List<Span> first = new ArrayList<>();
            if (!indent.isEmpty()) {
                first.add(Span.styled(indent, styles.normal()));
            }
            first.add(Span.styled(marker, styles.bullet()));
            emit(inline.parse(content), first, indent + " ".repeat(marker.length()));
        }

        /**
         * Paragraph text with inline formatting, keeping whatever indent the line arrived with.
         *
         * <p>The line breaker drops whitespace at the start of a line, which is right for a line the
         * WRAP created -- it should not begin with the space it broke on -- but wrong for the indent
         * the source line actually had. Losing it turned every aligned block the CLI prints,
         * continuation lines of printInfo and indented lists alike, into ragged prose.</p>
         */
        private void paragraph(String raw) {
            String     indent = PlainLineWrap.leadingIndent(raw);
            List<Span> first  = new ArrayList<>();
            if (!indent.isEmpty()) {
                first.add(Span.styled(indent, styles.normal()));
            }
            emit(inline.parse(raw.stripLeading()), first, indent);
        }

        private void emit(List<StyledRun> runs, List<Span> firstPrefix, String contIndent) {
            out.addAll(new StyledLineBreaker(prose, contIndent, styles.normal())
                               .breakLines(runs, firstPrefix));
        }
    }
}
