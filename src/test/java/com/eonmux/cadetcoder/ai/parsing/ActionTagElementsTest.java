package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ActionTagElementsTest {

    @Test
    void elementsAreReadUnderTheParameterNamesTheyStandFor() {
        Map<String, String> elements = new LinkedHashMap<>();
        elements.put("command", "read");
        elements.put("Path", "a.txt");
        elements.put("max", "20");
        elements.put("query", "TODO");
        elements.put("reason", "look");
        elements.put("mode", "fast");

        assertThat(ActionTagElements.parametersIn(elements))
            .containsOnly(Map.entry("file_path", "a.txt"), Map.entry("limit", 20),
                          Map.entry("pattern", "TODO"), Map.entry("mode", "fast"));
    }

    @Test
    void aLimitThatIsNotANumberIsKeptAsText() {
        assertThat(ActionTagElements.parametersIn(Map.of("count", "many"))).containsEntry("limit", "many");
    }

    @Test
    void theLastRationaleWins() {
        Map<String, String> elements = new LinkedHashMap<>();
        elements.put("reasoning", "first");
        elements.put("Explanation", "second");

        assertThat(ActionTagElements.reasoningIn(elements)).isEqualTo("second");
    }

    @Test
    void noRationaleIsEmpty() {
        assertThat(ActionTagElements.reasoningIn(Map.of("path", "a.txt"))).isEmpty();
    }
}
