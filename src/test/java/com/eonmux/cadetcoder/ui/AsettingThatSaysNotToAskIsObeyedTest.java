package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.UiConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ui.interactivePrompts} decides whether a run stops to ask.
 *
 * <p><b>The defect</b>: the setting existed, {@code /config} offered it, listed it and saved it, and
 * twenty-two commands each decided the same question by reading a system property directly. Turning
 * it off reported success and changed nothing.</p>
 */
class AsettingThatSaysNotToAskIsObeyedTest {

    private String                 saved;
    private UiConfig adoptedSection;
    private ActiveThemes           adoptedThemes;

    @BeforeEach
    void setUp() {
        saved = System.getProperty(InteractivePrompts.PROPERTY);
        System.clearProperty(InteractivePrompts.PROPERTY);
        adoptedSection = ConfiguredUi.section();
        adoptedThemes  = ConfiguredUi.themes();
    }

    @AfterEach
    void tearDown() {
        if (saved == null) {
            System.clearProperty(InteractivePrompts.PROPERTY);
        } else {
            System.setProperty(InteractivePrompts.PROPERTY, saved);
        }
        ConfiguredUi.adopt(adoptedSection, adoptedThemes);
    }

    private static void adopt(UiConfig ui) {
        ConfiguredUi.adopt(ui, new ActiveThemes(ui));
    }

    private static UiConfig configuredToAsk(boolean asking) {
        UiConfig ui = new UiConfig();
        ui.setInteractivePrompts(asking);
        return ui;
    }

    @Test
    void whatTheSettingSaysIsWhatHappens() {
        adopt(configuredToAsk(false));
        assertThat(InteractivePrompts.isOn())
                .as("the setting said not to ask")
                .isFalse();

        adopt(configuredToAsk(true));
        assertThat(InteractivePrompts.isOn()).isTrue();
    }

    @Test
    void oneRunCanSayOtherwiseOnTheCommandLine() {
        adopt(configuredToAsk(false));
        System.setProperty(InteractivePrompts.PROPERTY, "true");

        assertThat(InteractivePrompts.isOn())
                .as("what is asked for on this run beats what was saved")
                .isTrue();
    }

    @Test
    void theShippedSettingKeepsAsking() {
        adopt(new UiConfig());

        assertThat(InteractivePrompts.isOn())
                .as("acting unattended is the answer that cannot be taken back")
                .isTrue();
    }
}
