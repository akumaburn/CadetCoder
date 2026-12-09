package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

class PayloadParametersTest {

    @Test
    void aDiffIsKeptWhole() {
        String diff = "--- a/x\n+++ b/x\n-old\n+new\n";

        assertThat(PayloadParameters.patch(diff)).containsExactly(entry("patch", diff));
        assertThat(PayloadParameters.patch("  ")).isEmpty();
    }

    @Test
    void aShellLineIsKeptAsWrittenButTrimmed() {
        assertThat(PayloadParameters.bash("  grep -r \"foo bar\" .  ")).containsExactly(entry("command", "grep -r \"foo bar\" ."));
        assertThat(PayloadParameters.bash("")).isEmpty();
    }

    @Test
    void aJobLineIsKeptUnderTheRawArgumentsKey() {
        assertThat(PayloadParameters.job(" start make ")).containsExactly(entry(ParsedAction.RAW_ARGS_KEY, "start make"));
        assertThat(PayloadParameters.job("")).isEmpty();
    }

    @Test
    void aWriteTakesThePathThenTheContentVerbatim() {
        Map<String, Object> parameters = PayloadParameters.write("out.txt first line\n  second\nthird");

        assertThat(parameters).containsExactly(entry("file_path", "out.txt"),
                                               entry("content", "first line\n  second\nthird"));
    }

    @Test
    void aForcedWriteSaysSo() {
        assertThat(PayloadParameters.write("-f out.txt hello"))
            .containsExactly(entry("force", true), entry("file_path", "out.txt"), entry("content", "hello"));
    }

    @Test
    void aWriteWithoutAPathHasNone() {
        assertThat(PayloadParameters.write("")).isEmpty();
        assertThat(PayloadParameters.write("--force")).containsExactly(entry("force", true));
    }

    @Test
    void aWriteWithOnlyAPathHasNoContent() {
        assertThat(PayloadParameters.write("out.txt\r\n   \n")).containsExactly(entry("file_path", "out.txt"));
    }

    @Test
    void aMultieditTakesThePathThenTheEditBlocks() {
        Map<String, Object> parameters = PayloadParameters.multiedit("a.java\n<<<old\n===\nnew>>>");

        assertThat(parameters).containsExactly(entry("file_path", "a.java"), entry("edits", "<<<old\n===\nnew>>>"));
        assertThat(PayloadParameters.multiedit("")).isEmpty();
    }
}
