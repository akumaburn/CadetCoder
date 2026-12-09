package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class OnboardingBannerTest {

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void theBannerNamesTheToolHowToStartAndWhereSettingsLive() {
        Configuration config = new Configuration();
        config.setBaseDir("/somewhere/.cadet");

        OnboardingBanner.print(config);

        assertThat(output.getAllOutput())
                .contains("CadetCoder 1.0")
                .contains("Usage: cadet [OPTIONS] <command> [ARGS]")
                .contains("cadet login")
                .contains("(stored in /somewhere/.cadet/config.json)")
                .contains("Full option reference: cadet --help");
    }
}
