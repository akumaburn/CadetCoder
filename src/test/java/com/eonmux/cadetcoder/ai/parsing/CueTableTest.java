package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CueTableTest {

    private static final CueTable TABLE = CueTable.of(List.of(
        Map.entry("first", List.of("alpha", "beta")),
        Map.entry("second", List.of("beta", "gamma"))));

    @Test
    void theFirstRowWithACueInTheTextIsChosen() {
        assertThat(TABLE.firstCuedIn("a beta test")).contains("first");
    }

    @Test
    void aLaterRowIsChosenWhenOnlyItsCueAppears() {
        assertThat(TABLE.firstCuedIn("gamma rays")).contains("second");
    }

    @Test
    void nothingIsChosenWithoutACue() {
        assertThat(TABLE.firstCuedIn("delta")).isEmpty();
    }
}
