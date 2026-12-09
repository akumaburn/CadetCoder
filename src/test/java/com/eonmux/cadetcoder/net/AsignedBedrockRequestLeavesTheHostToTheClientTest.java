package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A request signed with AWS credentials can be built and sent, and the host it is signed for is
 * the host it is sent to.
 *
 * <p>SigV4 signs the {@code host} header, and {@link HttpClient} refuses that header from the
 * caller: it writes it from the URI. Set on the builder, it failed every signed request before it
 * left the process. Left to the client, the value sent has to be the value signed, including the
 * port, which both write only when it is not the scheme's default.</p>
 */
class AsignedBedrockRequestLeavesTheHostToTheClientTest {

    private static final Instant SIGNED_AT = Instant.parse("2026-03-01T10:00:00Z");
    private static final String  MODEL     = "anthropic.claude-v2";

    private static final AwsSigV4Signer.Credentials CREDENTIALS =
            new AwsSigV4Signer.Credentials("AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY", null);

    private static final String A_COMPLETION =
            "{\"output\":{\"message\":{\"content\":[{\"text\":\"hello\"}]}}}";

    private HttpServer server;

    private volatile String receivedHost;
    private volatile String receivedPath;
    private volatile String receivedAuthorization;
    private volatile String receivedDate;
    private volatile byte[] receivedBody;

    @BeforeEach
    void setUp() {
        System.setProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY, "1");
        System.setProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY, "5");
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY);
        System.clearProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY);
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void theSignedRequestIsBuiltWithItsSignatureAndWithoutAhostHeader() throws Exception {
        HttpClient transport = mock(HttpClient.class);
        HttpResponse<String> answered = answered();
        when(transport.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(answered));

        String reply = backend(BackendSettings.builder(MODEL).baseUrl("").region("us-east-1")
                                              .transport(transport))
                .complete(new PromptData("be brief", "hello"), Map.of());

        ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport).sendAsync(sent.capture(), any());
        HttpHeaders headers = sent.getValue().headers();
        assertThat(reply).isEqualTo("hello");
        assertThat(headers.firstValue("host")).isEmpty();
        assertThat(headers.firstValue("authorization")).hasValueSatisfying(authorization -> assertThat(authorization)
                .startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20260301/us-east-1/bedrock/aws4_request")
                .contains("SignedHeaders=content-type;host;x-amz-content-sha256;x-amz-date")
                .contains("Signature="));
        assertThat(headers.firstValue("x-amz-date")).hasValue("20260301T100000Z");
    }

    @Test
    void theHostTheClientSendsIsTheHostThatWasSigned() throws Exception {
        startServer();
        String endpoint = "http://localhost:" + server.getAddress().getPort();

        String reply = backend(BackendSettings.builder(MODEL).baseUrl(endpoint).region("us-east-1"))
                .complete(new PromptData("be brief", "hello"), Map.of());

        URI asSent = URI.create(endpoint + receivedPath);
        assertThat(reply).isEqualTo("hello");
        assertThat(receivedHost)
                .as("a port that is not the scheme's default is part of both")
                .isEqualTo(CanonicalRequest.host(asSent))
                .isEqualTo("localhost:" + server.getAddress().getPort());
        assertThat(receivedAuthorization)
                .as("the signature AWS would compute over the request as it arrived")
                .isEqualTo(signatureOver(URI.create("http://" + receivedHost + receivedPath)));
    }

    @Test
    void theSchemesDefaultPortIsLeftOutOfTheSignedHost() {
        assertThat(CanonicalRequest.host(URI.create("https://bedrock-runtime.us-east-1.amazonaws.com:443/x")))
                .isEqualTo("bedrock-runtime.us-east-1.amazonaws.com");
        assertThat(CanonicalRequest.host(URI.create("http://gateway.internal:80/x")))
                .isEqualTo("gateway.internal");
        assertThat(CanonicalRequest.host(URI.create("https://gateway.internal:8443/x")))
                .isEqualTo("gateway.internal:8443");
    }

    private static AmazonBedrockBackend backend(BackendSettings.Builder settings) {
        return new AmazonBedrockBackend(settings.awsCredentials(CREDENTIALS)
                                                .clock(Clock.fixed(SIGNED_AT, ZoneOffset.UTC))
                                                .build());
    }

    /** The authorization the signer gives the request as the server received it. */
    private String signatureOver(URI received) {
        assertThat(receivedDate).isEqualTo("20260301T100000Z");
        return AwsSigV4Signer.signedHeaders(
                new AwsSigV4Signer.SignableRequest("POST", received,
                                                   Map.of("content-type", "application/json"), receivedBody),
                new AwsSigV4Signer.SigningScope("us-east-1", "bedrock"), CREDENTIALS, SIGNED_AT)
                .get("authorization");
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                receivedBody = in.readAllBytes();
            }
            receivedHost          = exchange.getRequestHeaders().getFirst("Host");
            receivedPath          = exchange.getRequestURI().getRawPath();
            receivedAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
            receivedDate          = exchange.getRequestHeaders().getFirst("X-Amz-Date");
            byte[] out = A_COMPLETION.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    private static HttpResponse<String> answered() {
        @SuppressWarnings("unchecked")
        HttpResponse<String> reply = mock(HttpResponse.class);
        when(reply.statusCode()).thenReturn(200);
        when(reply.body()).thenReturn(A_COMPLETION);
        when(reply.headers()).thenReturn(HttpHeaders.of(Map.of(), (a, b) -> true));
        when(reply.uri()).thenReturn(URI.create("https://bedrock-runtime.us-east-1.amazonaws.com"));
        return reply;
    }
}
