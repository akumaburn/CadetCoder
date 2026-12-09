package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

class ParameterValuesTest {

    @Test
    void onlyAScalarHasScalarText() {
        assertThat(ParameterValues.scalarText(7)).isEqualTo("7");
        assertThat(ParameterValues.scalarText(List.of("a"))).isNull();
        assertThat(ParameterValues.scalarText(Map.of())).isNull();
        assertThat(ParameterValues.scalarText(null)).isNull();
    }

    @Test
    void theFirstPathIsTheFirstNonBlankElementTrimmed() {
        assertThat(ParameterValues.firstPathString(Arrays.asList(" ", null, " b.txt "))).isEqualTo("b.txt");
        assertThat(ParameterValues.firstPathString(" a.txt ")).isEqualTo("a.txt");
        assertThat(ParameterValues.firstPathString("  ")).isNull();
    }

    @Test
    void theFirstStringIsTakenFromTheFirstKeyThatHasOne() {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("path", null);
        parameters.put("file", List.of("x.txt"));

        assertThat(ParameterValues.firstString(parameters, "path", "file")).isEqualTo("x.txt");
        assertThat(ParameterValues.firstString(parameters, "other")).isNull();
    }

    @Test
    void aStringListIsSplitOnCommasAndWhitespace() {
        assertThat(ParameterValues.asStringList("a.txt, b.txt  c.txt")).containsExactly("a.txt", "b.txt", "c.txt");
        assertThat(ParameterValues.asStringList(List.of(" a ", "", "b"))).containsExactly("a", "b");
        assertThat(ParameterValues.asStringList(null)).isEmpty();
    }

    @Test
    void aListIsJoinedIntoACommandLine() {
        assertThat(ParameterValues.asCommandLine(List.of("ls", " -la ", ""))).isEqualTo("ls -la");
        assertThat(ParameterValues.asCommandLine(List.of(" "))).isNull();
        assertThat(ParameterValues.asCommandLine("pwd")).isEqualTo("pwd");
    }

    @Test
    void aFlagIsTrueWhenAnyKeySaysSo() {
        assertThat(ParameterValues.flagTrue(Map.of("all", " true "), "force", "all")).isTrue();
        assertThat(ParameterValues.flagTrue(Map.of("force", Boolean.TRUE), "force")).isTrue();
        assertThat(ParameterValues.flagTrue(Map.of("force", "no"), "force")).isFalse();
    }

    @Test
    void keysAreNormalisedAndTheFirstSpellingWins() {
        Map<Object, Object> source = new LinkedHashMap<>();
        source.put("Old_String", "a");
        source.put("old-string", "b");
        source.put(null, "ignored");

        assertThat(ParameterValues.normalizedKeys(source)).containsExactly(entry("oldstring", "a"));
        assertThat(ParameterValues.normalizeKey("Replace_All-x")).isEqualTo("replaceallx");
    }
}
