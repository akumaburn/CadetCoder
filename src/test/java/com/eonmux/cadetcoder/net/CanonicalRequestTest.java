package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.SortedMap;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class CanonicalRequestTest {

    private static final String EMPTY_HASH = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private static SortedMap<String, String> signing() {
        SortedMap<String, String> headers = new TreeMap<>();
        headers.put("host", "example.amazonaws.com");
        headers.put("x-amz-date", "20150830T123600Z");
        return headers;
    }

    @Test
    void theRequestIsLaidOutTheWayAwsSpellsIt() {
        // Act
        String canonical = CanonicalRequest.of("GET", URI.create("https://example.amazonaws.com/"), signing(),
                                               EMPTY_HASH);

        // Assert
        assertThat(canonical).isEqualTo("GET\n/\n\n"
                                        + "host:example.amazonaws.com\nx-amz-date:20150830T123600Z\n\n"
                                        + "host;x-amz-date\n" + EMPTY_HASH);
    }

    @Test
    void anEmptyPathIsTheRoot() {
        // Act
        String canonical = CanonicalRequest.of("GET", URI.create("https://example.amazonaws.com"), signing(),
                                               EMPTY_HASH);

        // Assert
        assertThat(canonical).startsWith("GET\n/\n");
    }

    @Test
    void eachPathSegmentIsEncodedAndTheSeparatorsAreKept() {
        // Act
        String canonical = CanonicalRequest.of(
                "POST", URI.create("https://bedrock-runtime.us-east-1.amazonaws.com/model/anthropic.claude-v2:1/converse"),
                signing(), EMPTY_HASH);

        // Assert
        assertThat(canonical.split("\n")[1]).isEqualTo("/model/anthropic.claude-v2%3A1/converse");
    }

    @Test
    void theQueryIsSortedByNameThenValueAndKeepsEveryRepeat() {
        // Act
        String canonical = CanonicalRequest.of("GET", URI.create("https://h/?b=2&a=2&a0=1&a=1&flag"), signing(),
                                               EMPTY_HASH);

        // Assert
        assertThat(canonical.split("\n")[2]).isEqualTo("a=1&a=2&a0=1&b=2&flag=");
    }

    @Test
    void aQueryIsDecodedOnceAndEncodedTheAwsWay() {
        // Act
        String canonical = CanonicalRequest.of("GET", URI.create("https://h/?q=a+b%20c&s=x%7Ey&p=%2F"),
                                               signing(), EMPTY_HASH);

        // Assert
        assertThat(canonical.split("\n")[2]).isEqualTo("p=%2F&q=a%20b%20c&s=x~y");
    }

    @Test
    void onlyTheUnreservedCharactersGoUnencoded() {
        assertThat(CanonicalRequest.uriEncode("AZaz09-_.~")).isEqualTo("AZaz09-_.~");
        assertThat(CanonicalRequest.uriEncode("a b/c:é")).isEqualTo("a%20b%2Fc%3A%C3%A9");
    }

    @Test
    void headerNamesAreLowerCasedAndValuesHaveTheirSpacesFolded() {
        assertThat(CanonicalRequest.headerName("Content-TYPE")).isEqualTo("content-type");
        assertThat(CanonicalRequest.headerValue("  a   b\tc ")).isEqualTo("a b c");
        assertThat(CanonicalRequest.headerValue(null)).isEmpty();
    }

    @Test
    void theHostCarriesItsPortOnlyWhenItIsNotTheSchemesOwn() {
        assertThat(CanonicalRequest.host(URI.create("https://h.example:443/x"))).isEqualTo("h.example");
        assertThat(CanonicalRequest.host(URI.create("http://h.example:80/x"))).isEqualTo("h.example");
        assertThat(CanonicalRequest.host(URI.create("https://h.example:8443/x"))).isEqualTo("h.example:8443");
        assertThat(CanonicalRequest.host(URI.create("https://h.example/x"))).isEqualTo("h.example");
    }

    @Test
    void theSignedHeaderNamesAreJoinedInOrder() {
        assertThat(CanonicalRequest.signedHeaderNames(signing())).isEqualTo("host;x-amz-date");
    }
}
