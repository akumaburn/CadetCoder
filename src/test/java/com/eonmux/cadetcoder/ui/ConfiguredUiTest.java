package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.UiConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ConfiguredUiTest {

    private UiConfig adoptedSection;
    private ActiveThemes           adoptedThemes;

    @Before
    public void rememberWhatTheConsoleIsDrawnWith() {
        adoptedSection = ConfiguredUi.section();
        adoptedThemes  = ConfiguredUi.themes();
    }

    @After
    public void putItBack() {
        ConfiguredUi.adopt(adoptedSection, adoptedThemes);
    }

    @Test
    public void theSectionInForceIsTheOneGiven() {
        Configuration configuration = new Configuration();
        ActiveThemes  themes        = new ActiveThemes(configuration.getUi());

        ConfiguredUi.adopt(configuration.getUi(), themes);

        assertThat(ConfiguredUi.section()).isSameAs(configuration.getUi());
        assertThat(ConfiguredUi.themes()).isSameAs(themes);
    }

    @Test
    public void nothingIsAdoptedInPlaceOfASection() {
        UiConfig ui = new UiConfig();

        assertThatThrownBy(() -> ConfiguredUi.adopt(null, new ActiveThemes(ui)))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ConfiguredUi.adopt(ui, null))
                .isInstanceOf(NullPointerException.class);
        assertThat(ConfiguredUi.section()).isSameAs(adoptedSection);
    }
}
