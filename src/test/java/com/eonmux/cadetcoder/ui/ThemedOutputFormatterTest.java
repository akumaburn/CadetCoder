package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.CadetHome;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.logging.LoggingConfiguration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.Await;
import org.junit.*;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import static com.eonmux.cadetcoder.testsupport.ConsoleAssertions.assertError;
import static com.eonmux.cadetcoder.testsupport.ConsoleAssertions.assertHeader;
import static com.eonmux.cadetcoder.testsupport.ConsoleAssertions.assertSubheader;
import static com.eonmux.cadetcoder.testsupport.ConsoleAssertions.assertSuccess;
import static com.eonmux.cadetcoder.testsupport.ConsoleAssertions.assertWarning;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test class for ThemedOutputFormatter
 */
public class ThemedOutputFormatterTest {

    private TestOutputCapture      outputCapture;
    private UiConfig adoptedSection;
    private ActiveThemes           adoptedThemes;

    @Before
    public void setUp() {
        outputCapture  = new TestOutputCapture();
        adoptedSection = ConfiguredUi.section();
        adoptedThemes  = ConfiguredUi.themes();
    }

    @After
    public void tearDown() {
        outputCapture.restore();
        ConfiguredUi.adopt(adoptedSection, adoptedThemes);
    }

    /** Draws the console with {@code ui} until the test ends. */
    private static void drawWith(UiConfig ui) {
        ConfiguredUi.adopt(ui, new ActiveThemes(ui));
    }

    /**
     * Draws the console in colour, in a theme that paints no panels.
     *
     * <p>What the interactive shell classifies is never painted: the shell owns the terminal there,
     * and the console withholds colour. A panel pads each line to its extent, so the tests of
     * marker layout and classification read lines the way the shell receives them.</p>
     */
    private static void drawWithoutPanels() {
        UiConfig ui = new UiConfig();
        ui.setColorTheme("default");
        drawWith(ui);
    }

    private static UiConfig verbosity(UiConfig.VERBOSITY level) {
        UiConfig ui = new UiConfig();
        ui.setVerbosityLevel(level.ordinal());
        return ui;
    }

    private static UiConfig colour(boolean enabled) {
        UiConfig ui = new UiConfig();
        ui.setColorEnabled(enabled);
        return ui;
    }

    @Test
    public void testPrintHeader() {
        ThemedOutputFormatter.printHeader("Test Header");

        // Classification rather than the literal decoration: the marker is chosen at runtime from
        // the terminal's encoding (Glyphs.system()), and what the shell actually depends on is that
        // the line classifies as a header.
        assertHeader(outputCapture.getStdout(), "Test Header");
    }

    @Test
    public void testPrintSubheader() {
        ThemedOutputFormatter.printSubheader("Test Subheader");

        assertSubheader(outputCapture.getStdout(), "Test Subheader");
    }

    @Test
    public void testPrintSuccess() {
        ThemedOutputFormatter.printSuccess("Operation completed");

        assertSuccess(outputCapture.getStdout(), "Operation completed");
    }

    @Test
    public void testPrintWarning() {
        ThemedOutputFormatter.printWarning("Warning message");

        assertWarning(outputCapture.getStdout(), "Warning message");
    }

    @Test
    public void testPrintError() {
        ThemedOutputFormatter.printError("Error occurred");

        String errorOutput = outputCapture.getStderr();
        assertError(errorOutput, "Error occurred");

        // The regression this guards: CadetLogger.error() used to echo a message printError had
        // already printed, and SLF4J added a third copy, so one error surfaced three times. It was
        // asserted as doesNotContain("✗") because that was the logger echo's marker; "✗" is now the
        // formatter's own error marker as well, so only the count still distinguishes one copy from
        // three -- and unlike the marker, the count says exactly what the requirement is.
        assertThat(countOccurrences(outputCapture.getAllOutput(), "Error occurred")).isEqualTo(1);
    }

    @Test
    public void testPrintErrorLogsToFileOnly() throws Exception {
        Path          baseDir = Files.createTempDirectory("themed-formatter-error-log");
        Configuration adopted = adoptedLoggingConfiguration();
        try {
            logInto(baseDir);
            resetLoggerState();

            ThemedOutputFormatter.printError("Formatter error to file");

            // Exactly one user-facing line, on stderr, with no console echo from the logger.
            String errorOutput = outputCapture.getStderr();
            assertError(errorOutput, "Formatter error to file");
            assertThat(countOccurrences(outputCapture.getAllOutput(), "Formatter error to file")).isEqualTo(1);

            // ... and the message is still recorded in the rotating log file.
            String logContent = awaitLogFileContent(baseDir.resolve("logs/cadet.log"),
                                                    "Formatter error to file");
            assertThat(logContent).contains("ERROR");
        } finally {
            restoreLoggingConfiguration(adopted);
            resetLoggerState();
            deleteRecursively(baseDir);
        }
    }

    @Test
    public void testPrintWarningLogsToFileOnly() throws Exception {
        Path          baseDir = Files.createTempDirectory("themed-formatter-warn-log");
        Configuration adopted = adoptedLoggingConfiguration();
        try {
            logInto(baseDir);
            resetLoggerState();

            ThemedOutputFormatter.printWarning("Formatter warning to file");

            assertWarning(outputCapture.getStdout(), "Formatter warning to file");
            assertThat(countOccurrences(outputCapture.getAllOutput(), "Formatter warning to file")).isEqualTo(1);

            String logContent = awaitLogFileContent(baseDir.resolve("logs/cadet.log"),
                                                    "Formatter warning to file");
            assertThat(logContent).contains("WARN");
        } finally {
            restoreLoggingConfiguration(adopted);
            resetLoggerState();
            deleteRecursively(baseDir);
        }
    }

    /**
     * Hands the loggers and the console a configuration whose base directory is a throwaway one,
     * so CadetLogger writes its log file there.
     */
    private static void logInto(Path baseDir) {
        Configuration config = new Configuration(new CadetHome(baseDir));
        config.getUi().setVerbosityLevel(UiConfig.VERBOSITY.NORMAL.ordinal());
        config.getUi().setColorEnabled(false);
        config.getLogging().setLogFile("logs/cadet.log");
        config.getLogging().setMaxLogSize(10);
        config.getLogging().setMaxLogFiles(5);
        LoggingConfiguration.adopt(config);
        drawWith(config.getUi());
    }

    /**
     * The configuration the loggers were handed before this test, to hand back to them after it.
     *
     * <p>The loggers are process-wide and keep the configuration they were last handed; reading it
     * is not part of their interface, because nothing but a test that replaces it needs to.</p>
     */
    private static Configuration adoptedLoggingConfiguration() throws Exception {
        return (Configuration) adoptedField().get(null);
    }

    /** Hands the loggers back what they held, including nothing at all. */
    private static void restoreLoggingConfiguration(Configuration previous) throws Exception {
        adoptedField().set(null, previous);
    }

    private static Field adoptedField() throws Exception {
        Field adopted = LoggingConfiguration.class.getDeclaredField("adopted");
        adopted.setAccessible(true);
        return adopted;
    }

    /**
     * Drops the cached CadetLogger instances so the next call builds one against the configuration
     * just handed over (and so later tests do not reuse a logger bound to a deleted temp directory),
     * and points the shared log writer at whatever configuration is live now.
     *
     * <p>The log file has a single writer for the whole process, and it resolved its destination
     * from whatever configuration was live when the first line was logged. Handing over -- or
     * taking back -- a configuration is a configuration change, so it is announced the same way
     * a {@code config logging.logFile} would be.</p>
     */
    private void resetLoggerState() throws Exception {
        Field cacheField = CadetLogger.class.getDeclaredField("loggerCache");
        cacheField.setAccessible(true);
        ((ConcurrentHashMap<?, ?>) cacheField.get(null)).clear();

        Field formatterLogger = ThemedOutputFormatter.class.getDeclaredField("logger");
        formatterLogger.setAccessible(true);
        formatterLogger.set(null, null);

        CadetLogger.reopenLogFile();
    }

    /**
     * Waits for the asynchronous logger thread to flush an entry containing the given fragment.
     */
    private static String awaitLogFileContent(Path logFile, String expectedFragment) throws Exception {
        Await.until("log file " + logFile + " to contain \"" + expectedFragment + "\"",
                    () -> readOrEmpty(logFile).contains(expectedFragment));
        return new String(Files.readAllBytes(logFile));
    }

    private static String readOrEmpty(Path logFile) {
        try {
            return Files.exists(logFile) ? new String(Files.readAllBytes(logFile)) : "";
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int index = haystack.indexOf(needle);
        while (index >= 0) {
            count++;
            index = haystack.indexOf(needle, index + needle.length());
        }
        return count;
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (!Files.exists(root)) {
            return;
        }
        Files.walk(root)
             .sorted((a, b) -> -a.compareTo(b))
             .map(Path::toFile)
             .forEach(File::delete);
    }

    @Test
    public void testPrintInfo() {
        drawWith(verbosity(UiConfig.VERBOSITY.NORMAL));

        ThemedOutputFormatter.printInfo("Info message");

        String output = AnsiStripper.strip(outputCapture.getStdout());
        assertThat(output).contains("Info message");
        assertThat(output).doesNotContain(Glyphs.system().infoMarker());
    }

    @Test
    public void testPrintInfo_VerbosityTooLow() {
        drawWith(verbosity(UiConfig.VERBOSITY.MINIMAL));

        ThemedOutputFormatter.printInfo("Info message");

        String output = outputCapture.getStdout();
        assertThat(output).isEmpty();
    }

    @Test
    public void testPrintCommand() {
        ThemedOutputFormatter.printCommand("git commit -m \"message\"");

        String output = outputCapture.getStdout();
        assertThat(output).contains("git commit -m \"message\"");
    }

    @Test
    public void testPrintPath() {
        ThemedOutputFormatter.printPath("/path/to/file.txt");

        String output = outputCapture.getStdout();
        assertThat(output).contains("/path/to/file.txt");
    }

    @Test
    public void testPrintString() {
        ThemedOutputFormatter.printString("string value");

        String output = outputCapture.getStdout();
        assertThat(output).contains("string value");
    }

    @Test
    public void testPrintAccent1() {
        ThemedOutputFormatter.printAccent1("accent text");

        String output = outputCapture.getStdout();
        assertThat(output).contains("accent text");
    }

    @Test
    public void testPrintAccent2() {
        ThemedOutputFormatter.printAccent2("accent2 text");

        String output = outputCapture.getStdout();
        assertThat(output).contains("accent2 text");
    }

    @Test
    public void testPrintDim() {
        ThemedOutputFormatter.printDim("dim text");

        String output = outputCapture.getStdout();
        assertThat(output).contains("dim text");
    }

    @Test
    public void testPrintBold() {
        ThemedOutputFormatter.printBold("bold text");

        String output = outputCapture.getStdout();
        assertThat(output).contains("bold text");
    }

    @Test
    public void testPrintCodeBlock_WithColors() {
        drawWith(colour(true));

        ThemedOutputFormatter.printCodeBlock("public class Test {}");

        String output = outputCapture.getStdout();
        assertThat(output).contains("public class Test {}");
        assertThat(output).contains("```");
    }

    @Test
    public void testPrintCodeBlock_WithoutColors() {
        drawWith(colour(false));

        ThemedOutputFormatter.printCodeBlock("public class Test {}");

        String output = outputCapture.getStdout();
        assertThat(output).contains("public class Test {}");
        assertThat(output).contains("```");
        // Should not contain ANSI escape codes
        assertThat(output).doesNotContain("\u001B[");
    }

    @Test
    public void testPrintTable_EmptyRows() {
        List<String[]> emptyRows = List.of();

        ThemedOutputFormatter.printTableWithHeader(emptyRows);

        String output = outputCapture.getStdout();
        assertThat(output).isEmpty();
    }

    @Test
    public void testPrintTable_WithHeader() {
        List<String[]> rows = Arrays.asList(
                new String[] {"Name", "Age", "City"},
                new String[] {"John", "25", "New York"},
                new String[] {"Jane", "30", "London"}
                                           );

        ThemedOutputFormatter.printTableWithHeader(rows);

        String output = outputCapture.getStdout();
        assertThat(output).contains("Name");
        assertThat(output).contains("Age");
        assertThat(output).contains("City");
        assertThat(output).contains("John");
        assertThat(output).contains("Jane");
        assertThat(output).contains("25");
        assertThat(output).contains("30");
        assertThat(output).contains("New York");
        assertThat(output).contains("London");
        // Header separator, drawn with the glyph set's rule character. A run of hyphens was both
        // Markdown's thematic break and its list bullet, so the shell's Markdown renderer replaced
        // this line with a full-width rule of its own.
        assertThat(output).contains(Glyphs.system().rule(4));
        // ... and no row carries trailing padding into a copy-paste.
        for (String line : output.split("\\R")) {
            assertThat(line).as("row should not be right-padded: \"%s\"", line).isEqualTo(stripTrailing(line));
        }
    }

    /** {@code String.stripTrailing()} spelled out, so the assertion above reads as its own intent. */
    private static String stripTrailing(String text) {
        return text.stripTrailing();
    }

    @Test
    public void testPrintTable_WithoutHeader() {
        List<String[]> rows = Arrays.asList(
                new String[] {"John", "25", "New York"},
                new String[] {"Jane", "30", "London"}
                                           );

        ThemedOutputFormatter.printTable(rows);

        String output = outputCapture.getStdout();
        assertThat(output).contains("John");
        assertThat(output).contains("Jane");
        assertThat(output).doesNotContain("---"); // No header separator
    }

    @Test
    public void testInitializeTheme() {
        UiConfig ui     = new UiConfig();
        ActiveThemes           themes = new ActiveThemes(ui);
        ui.setColorTheme("solarized-dark");

        themes.followConfiguration();

        assertThat(themes.shellTheme().getName()).isEqualTo("solarized-dark");
        assertThat(themes.consoleTheme().getName()).isEqualTo("solarized-dark");
    }

    @Test
    public void testInitializeTheme_EmptyThemeName() {
        UiConfig ui     = new UiConfig();
        ActiveThemes           themes = new ActiveThemes(ui);
        themes.useShellTheme("nord");
        TuiTheme               before = themes.shellTheme();
        ui.setColorTheme("");

        themes.followConfiguration();

        // Theme should remain unchanged
        assertThat(themes.shellTheme()).isEqualTo(before);
    }

    @Test
    public void aMultiLineMarkedMessageIsIndentedToTheColumnItsFirstLineStartedIn() {
        // A message is not always one line: an error routinely carries a detail line. Only the
        // first physical line used to get the marker, leaving every following line hanging in
        // column 0, unmarked and -- in the shell -- unclassifiable, so it rendered as unrelated
        // body text.
        ThemedOutputFormatter.printWarning("first line\nsecond line\nthird line");

        // ANSI-stripped: this class runs with colour enabled, so each line carries escape codes
        // around the marker -- which is also why classify() strips before matching. A notice is
        // painted as a chip (see paintPanel), so every line is padded to the block's common
        // extent: same length, same rectangle, continuation lines still at their indent.
        String[] lines = AnsiStripper.strip(outputCapture.getStdout()).split("\\R");
        String marker  = Glyphs.system().warningMarker();
        assertThat(lines[0]).startsWith(marker + " first line");
        assertThat(lines[1]).startsWith(" ".repeat(marker.length() + 1) + "second line");
        assertThat(lines[2]).startsWith(" ".repeat(marker.length() + 1) + "third line");
        assertThat(lines[0].length()).isEqualTo(lines[1].length()).isEqualTo(lines[2].length());
        // The chip hugs its own text: two columns of painted space beyond the widest line.
        int widestText = Math.max(lines[0].stripTrailing().length(),
                          Math.max(lines[1].stripTrailing().length(), lines[2].stripTrailing().length()));
        assertThat(lines[0].length()).isLessThanOrEqualTo(widestText + 2);
    }

    @Test
    public void aMultiLineHeaderClosesOnItsFirstLineNotItsLast() {
        // Only meaningful for the ASCII vocabulary, which has a closing delimiter. Appending it after
        // the LAST line produced "=== line one" / "    line two ===" -- delimiters that no longer
        // wrap anything, and a first line the classifier would not recognise as a header.
        drawWithoutPanels();
        ThemedOutputFormatter.printHeader("line one\nline two");

        String[] lines = AnsiStripper.strip(outputCapture.getStdout()).split("\\R");
        Glyphs   g     = Glyphs.system();
        assertThat(lines[0]).isEqualTo(g.headerMarker() + " line one" + g.headerCloser());
        assertThat(lines[1]).doesNotEndWith(g.headerCloser().isEmpty() ? "\u0000" : g.headerCloser());
        assertThat(OutputLineStyler.classify(lines[0])).isEqualTo(OutputLineStyler.Kind.HEADER);
    }

    @Test
    public void everyMarkedLineClassifiesAsWhatItWasPrintedAs() {
        // The contract the shell depends on: what the formatter emits, OutputLineStyler recognises.
        drawWithoutPanels();
        ThemedOutputFormatter.printSuccess("s");
        ThemedOutputFormatter.printWarning("w");
        ThemedOutputFormatter.printHeader("h");
        ThemedOutputFormatter.printSubheader("sub");
        ThemedOutputFormatter.printError("e");

        String out = AnsiStripper.strip(outputCapture.getStdout());
        assertThat(OutputLineStyler.classify(lineContaining(out, "s"))).isEqualTo(OutputLineStyler.Kind.SUCCESS);
        assertThat(OutputLineStyler.classify(lineContaining(out, "w"))).isEqualTo(OutputLineStyler.Kind.WARNING);
        assertThat(OutputLineStyler.classify(lineContaining(out, "h"))).isEqualTo(OutputLineStyler.Kind.HEADER);
        assertThat(OutputLineStyler.classify(lineContaining(out, "sub"))).isEqualTo(OutputLineStyler.Kind.SUBHEADER);
        assertThat(OutputLineStyler.classify(lineContaining(AnsiStripper.strip(outputCapture.getStderr()), "e")))
                .isEqualTo(OutputLineStyler.Kind.ERROR);
    }

    /** The first line of {@code output} whose text (after the marker and a space) is exactly {@code body}. */
    private static String lineContaining(String output, String body) {
        for (String line : output.split("\\R")) {
            if (line.endsWith(" " + body)) {
                return line;
            }
        }
        return "";
    }

    @Test
    public void aMessageEndingInANewlineDoesNotLeaveALineOfIndent() {
        // Callers routinely end a message with "\n" to leave a gap. Rendering that as a continuation
        // line produced a row containing nothing but the marker's indent -- invisible on screen, but
        // trailing whitespace in anything that copies, greps or logs the output.
        ThemedOutputFormatter.printInfo("Found 10 themes:\n");

        String[] lines = AnsiStripper.strip(outputCapture.getStdout()).split("\\R");
        assertThat(lines).hasSize(1);
        assertThat(lines[0]).isEqualTo("Found 10 themes:");
    }

    @Test
    public void anEmptyMessageIsABlankLineAndNotALoneMarker() {
        // A blank message is how a caller asks for a blank line between two blocks. Marking it
        // produced a line holding a marker, a space and nothing else -- a stray bullet on screen
        // and a line of trailing whitespace in anything that copied the output.
        ThemedOutputFormatter.printWarning("");

        String printed = AnsiStripper.strip(outputCapture.getStdout());
        assertThat(printed.strip()).isEmpty();
        assertThat(printed).doesNotContain(Glyphs.system().warningMarker());
    }

    @Test
    public void aNullMessageIsRenderedAsAnEmptyLineRatherThanThrowing() {
        // Printing must never fail its caller, whatever it is handed.
        ThemedOutputFormatter.printInfo(null);

        String printed = AnsiStripper.strip(outputCapture.getStdout());
        assertThat(printed.strip()).isEmpty();
        assertThat(printed).doesNotContain(Glyphs.system().infoMarker());
    }

    @Test
    public void aMessageContainingACodeFenceCannotSwallowWhatIsPrintedAfterIt() {
        // The hazard: the marker on the first line hides a fence that OPENS the message, while the
        // fence that CLOSES it survives the continuation indent and is then read as an opening
        // fence -- so the shell's Markdown renderer consumes everything printed afterwards, other
        // commands' output included, into one code box.
        ThemedOutputFormatter.printInfo("```java\nint x = 1;\n```\nThat is the change.");
        ThemedOutputFormatter.printSuccess("Done");

        String[] lines = AnsiStripper.strip(outputCapture.getStdout()).split("\\R");
        Glyphs   g     = Glyphs.system();

        // Every line of the block carries the marker, so no line of it can be read as a fence...
        for (int i = 0; i < 4; i++) {
            assertThat(lines[i]).startsWith(g.infoMarker() + " ");
            assertThat(OutputLineStyler.classify(lines[i])).isEqualTo(OutputLineStyler.Kind.INFO);
        }
        // ... and the line printed after it is still its own success line.
        assertThat(OutputLineStyler.classify(lines[4])).isEqualTo(OutputLineStyler.Kind.SUCCESS);
    }

    @Test
    public void aMessageWithNoFenceCarriesNothingInFrontOfAnyOfItsLines() {
        // The ordinary case, and the reason the marker went: a notice is prose, and its position
        // already says what it is. With no marker there is no width to hang the rest of it under,
        // so every line starts where the first one did.
        ThemedOutputFormatter.printInfo("first\nsecond");

        String[] lines = AnsiStripper.strip(outputCapture.getStdout()).split("\\R");
        assertThat(lines[0]).isEqualTo("first");
        assertThat(lines[1]).isEqualTo("second");
    }
}