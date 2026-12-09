package com.eonmux.cadetcoder.ui;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

public class ClipboardTest {

    /** ESC (0x1B) and BEL (0x07) framing of an OSC-52 sequence. */
    private static final String ESC = "\u001b";
    private static final String BEL = "";
    private static final String PREFIX = ESC + "]52;c;";

    @Test
    public void osc52ReturnsEmptyForNull() {
        assertThat(Clipboard.osc52(null)).isEmpty();
    }

    @Test
    public void osc52ReturnsEmptyForEmpty() {
        assertThat(Clipboard.osc52("")).isEmpty();
    }

    @Test
    public void osc52EncodesSimpleAsciiExactly() {
        String expected = PREFIX
                + Base64.getEncoder().encodeToString("hi".getBytes(StandardCharsets.UTF_8))
                + BEL;
        assertThat(Clipboard.osc52("hi")).isEqualTo(expected);
    }

    @Test
    public void osc52IsFramedByEscPrefixAndBelSuffix() {
        String sequence = Clipboard.osc52("anything");
        assertThat(sequence).startsWith(PREFIX);
        assertThat(sequence).endsWith(BEL);
    }

    @Test
    public void osc52RoundTripsAsciiPayload() {
        assertRoundTrip("hi");
    }

    @Test
    public void osc52RoundTripsMultiByteUnicode() {
        // café→✓ exercises 2-byte (é), 3-byte (→, ✓) UTF-8 sequences.
        assertRoundTrip("café→✓");
    }

    /** Only looks a tool up on {@code PATH}; nothing is copied. */
    @Test
    public void hasSystemClipboardNeverThrows() {
        assertThatCode(() -> Clipboard.ofThisMachine().hasSystemClipboard())
                .doesNotThrowAnyException();
    }

    @Test
    public void nothingIsCopiedForNullOrEmpty() {
        Tools     tools     = new Tools(0);
        Clipboard clipboard = new Clipboard("Linux", tools);

        assertThat(clipboard.systemCopy(null)).isFalse();
        assertThat(clipboard.systemCopy("")).isFalse();
        assertThat(tools.ran).isEmpty();
    }

    @Test
    public void onLinuxWaylandIsTriedFirstAndThenEachX11Tool() {
        Tools     tools     = new Tools(-1);
        Clipboard clipboard = new Clipboard("Linux", tools);

        assertThat(clipboard.systemCopy("text")).isFalse();
        assertThat(tools.ran).containsExactly(List.of("wl-copy"),
                                              List.of("xclip", "-selection", "clipboard"),
                                              List.of("xsel", "--clipboard", "--input"));
    }

    @Test
    public void theFirstToolThatWorksIsTheLastOneRun() {
        Tools     tools     = new Tools(1);
        Clipboard clipboard = new Clipboard("Linux", tools);

        assertThat(clipboard.systemCopy("café→✓")).isTrue();
        assertThat(tools.ran).containsExactly(List.of("wl-copy"),
                                              List.of("xclip", "-selection", "clipboard"));
        assertThat(new String(tools.fed, StandardCharsets.UTF_8))
                .as("the text goes to the tool as UTF-8")
                .isEqualTo("café→✓");
    }

    @Test
    public void macAndWindowsEachHaveTheirOwnTool() {
        Tools mac     = new Tools(0);
        Tools windows = new Tools(0);

        assertThat(new Clipboard("Mac OS X", mac).systemCopy("text")).isTrue();
        assertThat(new Clipboard("Windows 11", windows).systemCopy("text")).isTrue();

        assertThat(mac.ran).containsExactly(List.of("pbcopy"));
        assertThat(windows.ran).containsExactly(List.of("clip"));
    }

    @Test
    public void aClipboardIsThereWhenAToolCanBeFoundOnThePath() {
        Tools tools = new Tools(2);

        assertThat(new Clipboard("Linux", tools).hasSystemClipboard()).isTrue();
        assertThat(tools.ran).containsExactly(List.of("sh", "-c", "command -v wl-copy"),
                                              List.of("sh", "-c", "command -v xclip"),
                                              List.of("sh", "-c", "command -v xsel"));
        assertThat(new Clipboard("Linux", new Tools(-1)).hasSystemClipboard()).isFalse();
    }

    @Test
    public void onWindowsAToolIsLookedForWithWhere() {
        Tools tools = new Tools(0);

        assertThat(new Clipboard("Windows 11", tools).hasSystemClipboard()).isTrue();
        assertThat(tools.ran).containsExactly(List.of("where", "clip"));
    }

    /** Tools that record what was run and succeed only for the one at a given position. */
    private static final class Tools implements Clipboard.Tools {
        private final int                working;
        private final List<List<String>> ran = new ArrayList<>();
        private byte[]                   fed;

        /** @param working the position of the run that succeeds; any other number for none */
        private Tools(int working) {
            this.working = working;
        }

        @Override
        public boolean exitsCleanly(List<String> command, byte[] input) {
            ran.add(command);
            fed = input.clone();
            return ran.size() - 1 == working;
        }
    }

    /**
     * Strips the OSC-52 framing, base64-decodes the payload, and asserts the original UTF-8
     * string comes back unchanged.
     */
    private static void assertRoundTrip(String original) {
        String sequence = Clipboard.osc52(original);
        assertThat(sequence).startsWith(PREFIX).endsWith(BEL);

        String payload = sequence.substring(PREFIX.length(), sequence.length() - BEL.length());
        byte[] decoded = Base64.getDecoder().decode(payload);
        assertThat(new String(decoded, StandardCharsets.UTF_8)).isEqualTo(original);
    }
}
