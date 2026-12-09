package com.eonmux.cadetcoder.ai.providers;

import com.eonmux.cadetcoder.net.BackendSettings;
import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A backend reads the time to sign a request and to judge a provider's stated retry date. Read
 * from a clock nobody chose, a run whose clock is fixed would sign at the machine's moment instead;
 * so a backend is built only on the clock it was given.
 */
public class AbackendReadsOnlyTheClockItWasGivenTest {

    private final ProviderRegistry registry = new ProviderRegistry();

    @Test
    public void aConnectorGivenNoClockBuildsNoBackend() {
        assertThatThrownBy(() -> registry.get("openai").createBackend("gpt-x", "k", Map.of()))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("openai")
                .hasMessageContaining("onClock");
    }

    @Test
    public void settingsGivenNoClockAreNotBuilt() {
        assertThatThrownBy(() -> BackendSettings.builder("gpt-x").build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gpt-x")
                .hasMessageContaining("no clock");
    }

    @Test
    public void aConnectorGivenAClockBuildsOnIt() {
        TestClock clock = TestClock.standing();

        assertThat(registry.get("openai").onClock(clock).createBackend("gpt-x", "k", Map.of()))
                .isNotNull();
    }
}
