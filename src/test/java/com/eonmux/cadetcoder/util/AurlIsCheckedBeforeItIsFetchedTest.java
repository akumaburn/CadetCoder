package com.eonmux.cadetcoder.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code webfetch} is told about a URL before it asks the network for it: how a URL that is
 * nearly right is repaired, and why one that cannot be fetched is refused.
 */
class AurlIsCheckedBeforeItIsFetchedTest {

    @Test
    void aUrlWithoutAProtocolIsGivenHttps() {
        assertThat(WebAddress.normalizeURL("docs.oracle.com/javase")).isEqualTo("https://docs.oracle.com/javase");
    }

    @Test
    void aMistypedProtocolIsRepairedToHttps() {
        assertThat(WebAddress.normalizeURL("htps://docs.oracle.com")).isEqualTo("https://docs.oracle.com");
    }

    @Test
    void trailingSlashesAreDropped() {
        assertThat(WebAddress.normalizeURL("https://docs.oracle.com///")).isEqualTo("https://docs.oracle.com");
    }

    @Test
    void theFragmentOfAnApiAddressIsDropped() {
        assertThat(WebAddress.normalizeURL("https://host.io/api/items#top")).isEqualTo("https://host.io/api/items");
    }

    @Test
    void theFragmentOfAPageIsKept() {
        assertThat(WebAddress.normalizeURL("https://host.io/guide#top")).isEqualTo("https://host.io/guide#top");
    }

    @Test
    void somethingThatIsNotAHostIsLeftAsItWasWritten() {
        assertThat(WebAddress.normalizeURL("  not a url  ")).isEqualTo("not a url");
    }

    @Test
    void nothingNormalizesToNothing() {
        assertThat(WebAddress.normalizeURL(null)).isEmpty();
    }

    @Test
    void anOrdinaryAddressIsValid() {
        WebAddress.ValidationResult result = WebAddress.validateURL("https://docs.oracle.com/javase");

        assertThat(result.isValid()).isTrue();
        assertThat(result.getMessage()).isEqualTo("Valid URL");
    }

    @Test
    void anEmptyAddressIsRefused() {
        WebAddress.ValidationResult result = WebAddress.validateURL(" ");

        assertThat(result.isValid()).isFalse();
        assertThat(result.getMessage()).isEqualTo("URL cannot be empty");
    }

    @Test
    void aPlaceholderIsRefusedByName() {
        WebAddress.ValidationResult result = WebAddress.validateURL("https://example.com/page");

        assertThat(result.isValid()).isFalse();
        assertThat(result.getMessage()).isEqualTo("Placeholder URL detected: https://example.com/page");
    }

    @Test
    void aProtocolOtherThanHttpIsRefused() {
        WebAddress.ValidationResult result = WebAddress.validateURL("ftp://files.host.io/a");

        assertThat(result.isValid()).isFalse();
        assertThat(result.getMessage()).isEqualTo("URL must use http or https protocol");
    }

    @Test
    void anAddressWithNoProtocolThatCannotBeRepairedIsRefused() {
        WebAddress.ValidationResult result = WebAddress.validateURL("localhost");

        assertThat(result.isValid()).isFalse();
        assertThat(result.getMessage()).isEqualTo("URL must have a protocol (http:// or https://)");
    }

    @Test
    void aHostWithoutADomainIsRefused() {
        WebAddress.ValidationResult result = WebAddress.validateURL("http://intranet/page");

        assertThat(result.isValid()).isFalse();
        assertThat(result.getMessage()).isEqualTo("URL must have a valid domain name");
    }

    @Test
    void anAddressWithoutAHostIsRefused() {
        WebAddress.ValidationResult result = WebAddress.validateURL("http:///page");

        assertThat(result.isValid()).isFalse();
        assertThat(result.getMessage()).isEqualTo("URL must have a valid host");
    }

    @Test
    void anAddressThatDoesNotParseSaysWhy() {
        WebAddress.ValidationResult result = WebAddress.validateURL("https://bad host.io/");

        assertThat(result.isValid()).isFalse();
        assertThat(result.getMessage()).startsWith("Invalid URL format: ");
    }

    @Test
    void aPlaceholderIsReplacedWithARealSite() {
        assertThat(WebAddress.substitutePlaceholderURL("https://example.com/x")).isEqualTo("https://mozilla.org/x");
        assertThat(WebAddress.substitutePlaceholderURL("https://yoursite.io")).isEqualTo("https://www.github.com");
    }

    @Test
    void aRealAddressIsNotReplaced() {
        assertThat(WebAddress.substitutePlaceholderURL("https://docs.oracle.com")).isEqualTo("https://docs.oracle.com");
    }
}
