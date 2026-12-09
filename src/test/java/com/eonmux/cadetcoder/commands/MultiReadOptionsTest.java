package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The options of one {@code multiread} call, read from its arguments. */
class MultiReadOptionsTest {

    private static final String USAGE = "multiread <path...> [options]";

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
    void pathsAloneAreReadWithTheDefaultBudgets() {
        Optional<MultiReadOptions> options = MultiReadOptions.parse(new String[] {"a.txt", " b.txt "}, USAGE);

        assertThat(options).contains(new MultiReadOptions(List.of("a.txt", "b.txt"),
                MultiReadCommand.DEFAULT_LIMIT, 1, MultiReadCommand.DEFAULT_MAX_FILES,
                MultiReadCommand.DEFAULT_MAX_TOTAL_LINES));
    }

    @Test
    void everyBudgetCanBeSetAndTheShortNamesMeanTheLongOnes() {
        Optional<MultiReadOptions> options = MultiReadOptions.parse(new String[] {
                "a.txt", "-l", "3", "-o", "4", "--max-files", "5", "--max-total-lines", "6"}, USAGE);

        assertThat(options).contains(new MultiReadOptions(List.of("a.txt"), 3, 4, 5, 6));
    }

    @Test
    void aMissingValueIsReportedAndNothingIsRead() {
        Optional<MultiReadOptions> options = MultiReadOptions.parse(new String[] {"a.txt", "--limit"}, USAGE);

        assertThat(options).isEmpty();
        assertThat(output.getAllOutput()).contains("Option --limit requires a value");
    }

    @Test
    void aValueThatIsNotPositiveIsReported() {
        Optional<MultiReadOptions> options = MultiReadOptions.parse(new String[] {"a.txt", "--max-files", "0"}, USAGE);

        assertThat(options).isEmpty();
        assertThat(output.getAllOutput()).contains("--max-files must be greater than 0, got: 0");
    }

    @Test
    void aValueThatIsNotANumberIsReported() {
        Optional<MultiReadOptions> options = MultiReadOptions.parse(new String[] {"a.txt", "-o", "x"}, USAGE);

        assertThat(options).isEmpty();
        assertThat(output.getAllOutput()).contains("Invalid value for -o: 'x'");
    }

    @Test
    void anUnknownOptionIsReportedWithTheUsage() {
        Optional<MultiReadOptions> options = MultiReadOptions.parse(new String[] {"a.txt", "--all"}, USAGE);

        assertThat(options).isEmpty();
        assertThat(output.getAllOutput()).contains("Unknown option: --all").contains(USAGE);
    }

    @Test
    void thePathsCannotBeChangedAfterwards() {
        MultiReadOptions options = MultiReadOptions.parse(new String[] {"a.txt"}, USAGE).orElseThrow();

        assertThat(options.paths()).isUnmodifiable();
    }
}
