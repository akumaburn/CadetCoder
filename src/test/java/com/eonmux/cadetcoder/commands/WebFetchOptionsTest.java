package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How a {@code webfetch} reads what follows its URL. */
public class WebFetchOptionsTest {

    @Test
    public void wordsAfterTheUrlAreThePromptAndFlagsAreRead() {
        WebFetchOptions options = WebFetchOptions.parse(
                new String[] {"https://example.com", "list", "-f", "the", "--timeout", "12", "links"});

        assertThat(options.error()).isNull();
        assertThat(options.prompt()).isEqualTo("list the links");
        assertThat(options.force()).isTrue();
        assertThat(options.timeoutSec()).isEqualTo(12);
    }

    @Test
    public void aUrlAloneHasNoPromptAndTheDefaults() {
        WebFetchOptions options = WebFetchOptions.parse(new String[] {"https://example.com"});

        assertThat(options.prompt()).isEmpty();
        assertThat(options.force()).isFalse();
        assertThat(options.timeoutSec()).isEqualTo(WebFetchOptions.DEFAULT_TIMEOUT);
    }

    @Test
    public void aTimeoutFlagWithNothingAfterItIsPartOfThePrompt() {
        WebFetchOptions options = WebFetchOptions.parse(new String[] {"https://example.com", "-t"});

        assertThat(options.prompt()).isEqualTo("-t");
        assertThat(options.timeoutSec()).isEqualTo(WebFetchOptions.DEFAULT_TIMEOUT);
    }

    @Test
    public void aTimeoutThatIsNotAnumberIsRefused() {
        WebFetchOptions options = WebFetchOptions.parse(new String[] {"u", "-t", "soon"});

        assertThat(options.error()).isEqualTo("Invalid timeout value: soon");
    }

    @Test
    public void aTimeoutThatIsNotPositiveIsRefused() {
        WebFetchOptions options = WebFetchOptions.parse(new String[] {"u", "-t", "0"});

        assertThat(options.error()).isEqualTo("Timeout must be a positive integer");
    }
}
