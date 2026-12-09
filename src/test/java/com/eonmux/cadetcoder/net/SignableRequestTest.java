package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SignableRequestTest {

    private static final URI ENDPOINT = URI.create("https://bedrock-runtime.us-east-1.amazonaws.com/model/m/converse");

    @Test
    void whatItWasGivenCannotChangeUnderneathItOnceSigned() {
        // Arrange
        Map<String, String> headers = new LinkedHashMap<>(Map.of("content-type", "application/json"));
        byte[]              payload = {1, 2, 3};

        // Act
        AwsSigV4Signer.SignableRequest request = new AwsSigV4Signer.SignableRequest("POST", ENDPOINT, headers, payload);
        headers.put("x-later", "added");
        payload[0] = 9;

        // Assert
        assertThat(request.headers()).containsOnlyKeys("content-type");
        assertThat(request.payload()).containsExactly(1, 2, 3);
    }

    @Test
    void whatItHandsOutCannotChangeItEither() {
        // Arrange
        AwsSigV4Signer.SignableRequest request =
                new AwsSigV4Signer.SignableRequest("POST", ENDPOINT, Map.of(), new byte[] {1});

        // Act
        request.payload()[0] = 9;

        // Assert
        assertThat(request.payload()).containsExactly(1);
        assertThatThrownBy(() -> request.headers().put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void noHeadersAndNoBodyAreEmptyRatherThanAbsent() {
        // Act
        AwsSigV4Signer.SignableRequest request = new AwsSigV4Signer.SignableRequest("GET", ENDPOINT, null, null);

        // Assert
        assertThat(request.headers()).isEmpty();
        assertThat(request.payload()).isEmpty();
    }
}
