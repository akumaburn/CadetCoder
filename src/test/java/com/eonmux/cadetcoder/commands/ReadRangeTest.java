package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The range a {@code read} shows, as its options say it. */
class ReadRangeTest {

    private final LoggingCommandSupport log = new LoggingCommandSupport() { };

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    @Test
    void aPathAloneReadsTheDefaultRange() {
        ReadRange range = ReadRange.parse(new String[] {"a.txt"}, log);

        assertThat(range).isEqualTo(new ReadRange(ReadRange.DEFAULT_LIMIT, ReadRange.DEFAULT_OFFSET));
    }

    @Test
    void theLongAndShortOptionsSetTheRange() {
        ReadRange range = ReadRange.parse(new String[] {"a.txt", "-l", "5", "--offset", "7"}, log);

        assertThat(range).isEqualTo(new ReadRange(5, 7));
    }

    @Test
    void aValueThatIsNotPositiveFallsBackToTheDefaultAndSaysSo() {
        ReadRange range = ReadRange.parse(new String[] {"a.txt", "--limit", "0"}, log);

        assertThat(range.limit()).isEqualTo(ReadRange.DEFAULT_LIMIT);
        assertThat(output.getAllOutput()).contains("Invalid limit value: 0. Using default: 2000");
    }

    @Test
    void aValueThatIsNotANumberFallsBackToTheDefaultAndSaysSo() {
        ReadRange range = ReadRange.parse(new String[] {"a.txt", "-o", "ten"}, log);

        assertThat(range.offset()).isEqualTo(ReadRange.DEFAULT_OFFSET);
        assertThat(output.getAllOutput()).contains("Invalid offset format: ten. Using default: 1");
    }

    @Test
    void anOptionWithoutItsValueIsNamedAsIgnored() {
        ReadRange.parse(new String[] {"a.txt", "--limit"}, log);

        assertThat(output.getAllOutput()).contains("Option --limit requires a value. Ignoring.");
    }

    @Test
    void anUnknownOptionIsNamedAsIgnored() {
        ReadRange.parse(new String[] {"a.txt", "--all"}, log);

        assertThat(output.getAllOutput()).contains("Unknown option: --all. Ignoring.");
    }

    @Test
    void aSecondFileIsNamedAndMultireadOffered() {
        ReadRange.parse(new String[] {"a.txt", "b.txt"}, log);

        assertThat(output.getAllOutput())
                .contains("read takes ONE file; ignoring extra argument: b.txt")
                .contains("multiread a.txt b.txt ...");
    }

    @Test
    void theFirstLineIsNeverBeforeTheFileStarts() {
        assertThat(new ReadRange(10, -4).firstLine()).isEqualTo(1);
    }

    @Test
    void theLastLineOfAhugeRangeDoesNotOverflow() {
        ReadRange range = new ReadRange(Integer.MAX_VALUE, Integer.MAX_VALUE);

        assertThat(range.lastLine()).isEqualTo(2L * Integer.MAX_VALUE - 1);
    }
}
