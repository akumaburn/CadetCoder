package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import java.net.http.HttpClient;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@RunWith (MockitoJUnitRunner.class)
public class AbstractLLMBackendTest {

    private static final String         MODEL_NAME   = "test-model";
    private static final String         API_ENDPOINT = "http://test-endpoint";
    @Mock
    private HttpClient mockHttpClient;
    private              TestLLMBackend testBackend;

    @Before
    public void setUp() {
        testBackend = new TestLLMBackend(MODEL_NAME, API_ENDPOINT, false,
                                         new BackendLink(mockHttpClient, TestClock.standing()));
    }

    @Test
    public void constructor_InitializesFieldsCorrectly() {
        assertThat(testBackend.getModelName()).isEqualTo(MODEL_NAME);
        assertThat(testBackend.isAvailable()).isFalse();
        assertThat(testBackend.getApiEndpoint()).isEqualTo(API_ENDPOINT);
        assertThat(testBackend.transport()).isSameAs(mockHttpClient);
    }

    @Test
    public void constructor_RefusesToBuildABackendWithNothingToSendOn() {
        assertThatThrownBy(() -> new TestLLMBackend(MODEL_NAME, API_ENDPOINT, false, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("client to send on");
    }

    @Test
    public void constructor_WithNullModelName_HandlesGracefully() {
        TestLLMBackend backend = new TestLLMBackend(null, API_ENDPOINT, false);

        assertThat(backend.getModelName()).isNull();
        assertThat(backend.getApiEndpoint()).isEqualTo(API_ENDPOINT);
    }

    @Test
    public void constructor_WithNullApiEndpoint_HandlesGracefully() {
        TestLLMBackend backend = new TestLLMBackend(MODEL_NAME, null, false);

        assertThat(backend.getModelName()).isEqualTo(MODEL_NAME);
        assertThat(backend.getApiEndpoint()).isNull();
    }

    @Test
    public void getModelName_ReturnsCorrectValue() {
        // Given
        String         customModel = "custom-model-v2";
        TestLLMBackend backend     = new TestLLMBackend(customModel, API_ENDPOINT, false);

        // When
        String modelName = backend.getModelName();

        // Then
        assertThat(modelName).isEqualTo(customModel);
    }

    @Test
    public void isAvailable_IsWhatTheBackendDecides() {
        // Given
        TestLLMBackend available = new TestLLMBackend(MODEL_NAME, API_ENDPOINT, true);

        // When
        boolean answer = available.isAvailable();

        // Then
        assertThat(answer).isTrue();
    }

    @Test
    public void httpClient_IsTheSharedOneWhenNoneIsGiven() {
        assertThat(new LlamaServerBackend(MODEL_NAME, API_ENDPOINT, sharedLink(),
                                          ManualTicker.standing()).transport())
                .isSameAs(AbstractLLMBackend.sharedTransport());
        assertThat(new OpenAICompatibleBackend(BackendSettings.builder(MODEL_NAME)
                                                              .baseUrl(API_ENDPOINT)
                                                              .clock(TestClock.standing())
                                                              .build())
                           .transport())
                .isSameAs(AbstractLLMBackend.sharedTransport());
    }

    @Test
    public void complete_MustBeImplementedBySubclass() {
        // Given
        PromptData          promptData = new PromptData("system", "user");
        Map<String, Object> parameters = new HashMap<>();

        // When/Then
        assertThatThrownBy(() -> testBackend.complete(promptData, parameters))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("Subclass must implement complete method");
    }

    @Test
    public void httpClient_HasAConnectTimeout() {
        // Without one, a black-holed endpoint hangs the CLI forever: the per-request timeout only
        // covers the exchange once the connection is established.
        HttpClient shared = new LlamaServerBackend(MODEL_NAME, API_ENDPOINT, sharedLink(),
                                                   ManualTicker.standing()).transport();

        assertThat(shared.connectTimeout()).isPresent();
        assertThat(shared.connectTimeout().get())
                .isEqualTo(java.time.Duration.ofSeconds(AbstractLLMBackend.DEFAULT_CONNECT_TIMEOUT_SECONDS));
    }

    @Test
    public void httpClient_IsSharedAcrossBackends() {
        // One pooled client per process instead of one per backend instance: reuses connections and
        // stops each backend from leaking its own selector thread.
        LlamaServerBackend   local  = new LlamaServerBackend(MODEL_NAME, API_ENDPOINT, sharedLink(),
                                                             ManualTicker.standing());
        OpenAIBackend        hosted = new OpenAIBackend(
                OpenAiBackendSettings.of("other-model", "http://other", "key", sharedLink()),
                ManualTicker.standing());
        AmazonBedrockBackend aws    = new AmazonBedrockBackend(
                BackendSettings.builder("third-model").baseUrl("http://third")
                               .clock(TestClock.standing()).build());

        assertThat(hosted.transport()).isSameAs(local.transport());
        assertThat(aws.transport()).isSameAs(local.transport());
    }

    @Test
    public void providerId_DefaultsToTheEndpointHost() {
        TestLLMBackend backend = new TestLLMBackend(MODEL_NAME, "https://api.deepseek.com/v1", false);

        assertThat(backend.provider()).isEqualTo("api.deepseek.com");
    }

    @Test
    public void providerId_FallsBackWhenTheEndpointIsUnusable() {
        assertThat(new TestLLMBackend(MODEL_NAME, null, false).provider()).isEqualTo("unknown");
        assertThat(new TestLLMBackend(MODEL_NAME, "not a url", false).provider()).isEqualTo("not a url");
    }

    @Test
    public void providerId_IsTheOneTheConnectorNames() {
        // Given
        TestLLMBackend backend = new TestLLMBackend(MODEL_NAME, "https://api.deepseek.com/v1", "deepseek");

        // Then
        assertThat(backend.provider()).isEqualTo("deepseek");
    }

    @Test
    public void providerId_ABlankNameLeavesTheHost() {
        assertThat(new TestLLMBackend(MODEL_NAME, "https://api.deepseek.com/v1", "  ").provider())
                .isEqualTo("api.deepseek.com");
    }

    @Test
    public void multipleInstances_HaveIndependentState() {
        // Given
        TestLLMBackend backend1 = new TestLLMBackend("model1", "endpoint1", true);
        TestLLMBackend backend2 = new TestLLMBackend("model2", "endpoint2", false);

        // Then
        assertThat(backend1.getModelName()).isEqualTo("model1");
        assertThat(backend2.getModelName()).isEqualTo("model2");
        assertThat(backend1.getApiEndpoint()).isEqualTo("endpoint1");
        assertThat(backend2.getApiEndpoint()).isEqualTo("endpoint2");
        assertThat(backend1.isAvailable()).isTrue();
        assertThat(backend2.isAvailable()).isFalse();
    }

    @Test
    public void httpClient_IsTheOneTheBackendIsGiven() {
        // When
        LlamaServerBackend local = new LlamaServerBackend(MODEL_NAME, API_ENDPOINT,
                                                          new BackendLink(mockHttpClient,
                                                                          TestClock.standing()),
                                                                          ManualTicker.standing());
        AnthropicBackend   built = new AnthropicBackend(BackendSettings.builder(MODEL_NAME)
                                                                       .transport(mockHttpClient)
                                                                       .clock(TestClock.standing())
                                                                       .build());

        // Then
        assertThat(local.transport()).isSameAs(mockHttpClient);
        assertThat(built.transport()).isSameAs(mockHttpClient);
    }

    @Test
    public void httpClient_GivenToOneBackendIsNotGivenToAnother() {
        // Given
        new LlamaServerBackend(MODEL_NAME, API_ENDPOINT,
                               new BackendLink(mockHttpClient, TestClock.standing()),
                               ManualTicker.standing());

        // When
        LlamaServerBackend other = new LlamaServerBackend("other-model", "http://other", sharedLink(),
                                                          ManualTicker.standing());

        // Then
        assertThat(other.transport()).isNotSameAs(mockHttpClient);
    }

    /** @return the client every backend shares when none is given, with a clock that stands still */
    private static BackendLink sharedLink() {
        return BackendLink.shared(TestClock.standing());
    }

    /** The smallest backend there is: it decides its availability and asks for nothing. */
    private static final class TestLLMBackend extends AbstractLLMBackend {

        private final boolean available;

        TestLLMBackend(String modelName, String apiEndpoint, boolean available) {
            this(modelName, apiEndpoint, available, sharedLink());
        }

        TestLLMBackend(String modelName, String apiEndpoint, boolean available, BackendLink link) {
            super(modelName, apiEndpoint, null, link);
            this.available = available;
        }

        /** An unavailable backend serving a named provider. */
        TestLLMBackend(String modelName, String apiEndpoint, String providerId) {
            super(modelName, apiEndpoint, providerId, BackendLink.shared(TestClock.standing()));
            this.available = false;
        }

        @Override
        public String complete(PromptData promptData, Map<String, Object> parameters) {
            throw new UnsupportedOperationException("Subclass must implement complete method");
        }

        @Override
        public boolean isAvailable() {
            return available;
        }

        String provider() {
            return providerId();
        }
    }
}
