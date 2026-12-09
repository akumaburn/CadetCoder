package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ModelWindowSettingTest {

    @Test
    void aWholeNumberIsAWindow() {
        assertThat(ModelWindowSetting.windowOf(" 131072 ")).isEqualTo(131_072);
    }

    @Test
    void digitsMayBeGroupedWithCommasOrUnderscores() {
        assertThat(ModelWindowSetting.windowOf("131,072")).isEqualTo(131_072);
        assertThat(ModelWindowSetting.windowOf("131_072")).isEqualTo(131_072);
    }

    @Test
    void anythingButAPositiveWholeNumberIsRefused() {
        assertThat(ModelWindowSetting.windowOf("lots")).isEqualTo(-1);
        assertThat(ModelWindowSetting.windowOf("0")).isEqualTo(-1);
        assertThat(ModelWindowSetting.windowOf("-5")).isEqualTo(-1);
        assertThat(ModelWindowSetting.windowOf("")).isEqualTo(-1);
        assertThat(ModelWindowSetting.windowOf(null)).isEqualTo(-1);
    }

    @Test
    void aNumberTooLargeForAWindowIsRefused() {
        assertThat(ModelWindowSetting.windowOf("99999999999")).isEqualTo(-1);
    }
}
