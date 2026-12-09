package com.eonmux.cadetcoder.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A value typed for a setting is read as the type the setting holds, and a value it cannot hold is
 * refused with a message that names both.
 */
class AvalueIsReadAsTheTypeItsSettingHoldsTest {

    @Test
    void aWholeNumberMayBeTypedWithSpaceAroundIt() {
        assertThat(SettingValues.atLeast("maxFiles", " 12 ", 1)).isEqualTo(12);
    }

    @Test
    void noValueIsRefusedAsAWholeNumber() {
        assertThatThrownBy(() -> SettingValues.atLeast("maxFiles", null, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxFiles takes a whole number, not 'null'.");
    }

    @Test
    void aWordIsRefusedAsAWholeNumberAndTheParseFailureIsKept() {
        assertThatThrownBy(() -> SettingValues.atLeast("maxFiles", "many", 1))
                .hasMessage("maxFiles takes a whole number, not 'many'.")
                .hasCauseInstanceOf(NumberFormatException.class);
    }

    @Test
    void aNumberBelowTheFloorIsRefused() {
        assertThatThrownBy(() -> SettingValues.atLeast("maxFiles", "0", 1))
                .hasMessage("maxFiles must be at least 1; '0' is not.");
    }

    @Test
    void aFractionOutsideItsRangeIsRefused() {
        assertThatThrownBy(() -> SettingValues.within("trigger", "1.5", 0.05, 1.0))
                .hasMessage("trigger must be between 0.05 and 1.0; '1.5' is not.");
    }

    @Test
    void noValueIsRefusedAsANumber() {
        assertThatThrownBy(() -> SettingValues.within("trigger", null, 0.05, 1.0))
                .hasMessage("trigger takes a number, not 'null'.");
    }

    @Test
    void aBooleanIsOnlyTrueOrFalse() {
        assertThat(SettingValues.asBoolean("sandboxMode", "TRUE")).isTrue();
        assertThatThrownBy(() -> SettingValues.asBoolean("sandboxMode", "yes"))
                .hasMessage("sandboxMode takes true or false, not 'yes'.");
    }

    @Test
    void aListIsSplitAtCommasAndNothingElse() {
        assertThat(SettingValues.asList("a, b,")).containsExactly("a", " b");
        assertThat(SettingValues.asList(null)).isEmpty();
    }

    @Test
    void theVerbosityLevelIsOneOfThree() {
        assertThat(SettingValues.withinLevels("verbosityLevel", "2")).isEqualTo(2);
        assertThatThrownBy(() -> SettingValues.withinLevels("verbosityLevel", "3"))
                .hasMessage("verbosityLevel is 0 (minimal), 1 (normal) or 2 (verbose); '3' is not.");
    }
}
