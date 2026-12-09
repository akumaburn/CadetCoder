package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.templates.LegacyTemplate;

import com.eonmux.cadetcoder.Services;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.net.LLMAuthException;
import com.eonmux.cadetcoder.net.LLMEmptyResponseException;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.net.ProviderExchange;
import com.eonmux.cadetcoder.net.WireKnowledge;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

public class CompletionServiceTest {

    private final TestServices services = TestServices.create();

    private CompletionService completionService;

    @BeforeEach
    void setUp() {
        // The retries under test are about WHICH failures repeat, not about how long the pause is;
        // paying a real second per attempt buys the assertions nothing.
        System.setProperty(CompletionService.RETRY_BACKOFF_PROPERTY, "0");
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(CompletionService.RETRY_BACKOFF_PROPERTY);
    }

    @Test
    void testComplete_Success() throws Exception {
        aTestModel();

        // Through the program's own selection: with no local model running, the API client is the
        // one that answers.
        AIClient mockAPIClient = mock(AIClient.class);
        when(mockAPIClient.isAvailable()).thenReturn(true);
        when(mockAPIClient.getModelName()).thenReturn("test-api-model");
        when(mockAPIClient.complete(any(PromptData.class), anyMap())).thenReturn("AI response");

        completionService = answeredBy(selectingFrom(withoutALocalModel(mockAPIClient)));

        PromptData promptData = new PromptData("system", "user", LegacyTemplate.ALPACA_SYSTEM);
        assertThat(completionService.complete(promptData, new HashMap<>())).isEqualTo("AI response");

        // The map is not the caller's instance: the configured temperature, token ceiling and
        // timeout are filled into a copy of it on the way past (see RequestSettings), which is what
        // makes those three settings mean anything on the path a provider takes.
        ArgumentCaptor<PromptData> sent = ArgumentCaptor.forClass(PromptData.class);
        verify(mockAPIClient).complete(sent.capture(), anyMap());
        assertComposedFrom(sent.getValue());
        assertThat(sent.getValue().getSystemPrompt())
                .contains(services.model().principles().principles());
        // Marked as the model's turn: a restored conversation has to read as one, and the
        // user's half is recorded separately by the command that knows the real request.
        assertThat(services.session().getConversationHistory()).containsExactly("AI: AI response");
    }

    @Test
    void anAnswerThatDiscussesTimeoutsIsNotMistakenForOne() throws Exception {
        // A completion's text is arbitrary. Scanning it for failure wording throws away a correct
        // answer and re-requests it -- and it does so exactly when the user is asking about
        // failures, which is when they can least afford a silently doubled bill and a lost reply.
        aTestModel();

        AIClient client = stubbedClient();

        String answer = "Your request timed out because the provider was slow to respond.";
        when(client.complete(any(PromptData.class), anyMap())).thenReturn(answer);

        completionService = answeredBy(client);

        String result = completionService.complete(new PromptData("system", "user"), new HashMap<>());

        assertThat(result).isEqualTo(answer);
        verify(client, times(1)).complete(any(PromptData.class), anyMap());
    }

    @Test
    void aBackendTimeoutSentinelIsStillRetried() throws Exception {
        // The check exists for the legacy backends that RETURNED "Error: ..." instead of throwing.
        // Anchoring it to that sentinel keeps the behaviour without reading the model's prose.
        aTestModel();

        AIClient client = stubbedClient();

        when(client.complete(any(PromptData.class), anyMap()))
                .thenReturn("Error: the request timed out")
                .thenReturn("recovered");

        completionService = answeredBy(client);

        String result = completionService.complete(new PromptData("system", "user"), new HashMap<>());

        assertThat(result).isEqualTo("recovered");
        verify(client, times(2)).complete(any(PromptData.class), anyMap());
    }

    @Test
    void testComplete_WithOptions() throws Exception {
        aTestModel();

        AIClient client = stubbedClient();
        when(client.complete(any(PromptData.class), anyMap())).thenReturn("AI response with options");

        completionService = answeredBy(client);

        // Test with options
        PromptData          promptData = new PromptData("system", "user", LegacyTemplate.ALPACA_SYSTEM);
        Map<String, Object> options    = new HashMap<>();
        options.put("temperature", 0.5);
        options.put("max_tokens", 1000);

        String result = completionService.complete(promptData, options);

        // Verify
        assertThat(result).isEqualTo("AI response with options");
        ArgumentCaptor<PromptData> sent = ArgumentCaptor.forClass(PromptData.class);
        verify(client).complete(sent.capture(), argThat(map ->
                        map.get("temperature").equals(0.5) &&
                        map.get("max_tokens").equals(1000)
                                                       ));
        assertComposedFrom(sent.getValue());
        assertThat(services.session().getConversationHistory())
                .containsExactly("AI: AI response with options");
    }

    @Test
    void testComplete_ProviderFailurePropagatesAsTypedException() throws Exception {
        // Regression: a failed provider call used to come back as ordinary completion text
        // ("Error: Request failed with status 403"), so callers could not tell it apart from a real
        // answer and reported success. It must now leave on the typed failure channel.
        AIClient client = stubbedClient();

        when(client.complete(any(PromptData.class), anyMap()))
                .thenThrow(new LLMAuthException(
                        ProviderExchange.to("openai", "gpt-4", "https://api.openai.com/v1")
                                        .answered(403, "no access")));

        completionService = answeredBy(client);

        PromptData promptData = new PromptData("system", "user", LegacyTemplate.ALPACA_SYSTEM);

        assertThatThrownBy(() -> completionService.complete(promptData, new HashMap<>()))
                .isInstanceOf(LLMAuthException.class)
                .hasMessageContaining("HTTP 403")
                .hasMessageContaining("The key was accepted");

        // A failed call is not part of the conversation.
        assertThat(services.session().getConversationHistory()).isEmpty();
        // The backend owns the retry policy, so the service must not multiply the attempts.
        verify(client, times(1)).complete(any(PromptData.class), anyMap());
    }

    @Test
    void testComplete_EmptyResponsesFailInsteadOfReturningBlankText() throws Exception {
        // Regression: `response` was seeded with "" and the final `response != null ? response : ...`
        // therefore always chose the empty string, making the intended "AI completion failed"
        // fallback unreachable and a total failure indistinguishable from a blank answer.
        AIClient client = stubbedClient();

        when(client.complete(any(PromptData.class), anyMap())).thenReturn("   ");

        completionService = answeredBy(client);

        PromptData promptData = new PromptData("system", "user", LegacyTemplate.ALPACA_SYSTEM);

        assertThatThrownBy(() -> completionService.complete(promptData, new HashMap<>()))
                .isInstanceOf(LLMEmptyResponseException.class)
                .hasMessageContaining("AI completion failed after 2 attempts")
                .hasMessageContaining("empty response");

        assertThat(services.session().getConversationHistory()).isEmpty();
    }

    @Test
    void testComplete_UnexpectedFailureIsWrappedInATypedException() throws Exception {
        AIClient client = stubbedClient();

        when(client.complete(any(PromptData.class), anyMap()))
                .thenThrow(new IllegalArgumentException("boom"));

        completionService = answeredBy(client);

        PromptData promptData = new PromptData("system", "user", LegacyTemplate.ALPACA_SYSTEM);

        assertThatThrownBy(() -> completionService.complete(promptData, new HashMap<>()))
                .isInstanceOf(LLMException.class)
                .hasMessageContaining("AI completion failed after 2 attempts")
                .hasMessageContaining("boom")
                .hasCauseInstanceOf(IllegalArgumentException.class);
    }

    /** Any failure without a type, not only the two a client documents, is retried and typed. */
    @Test
    void aDefectInTheClientIsRetriedAndRaisedAsAtypedFailure() throws Exception {
        AIClient client = stubbedClient();
        when(client.complete(any(PromptData.class), anyMap()))
                .thenThrow(new NullPointerException("a client with a defect"));
        completionService = answeredBy(client);

        assertThatThrownBy(() -> completionService.complete(new PromptData("system", "user"), new HashMap<>()))
                .isInstanceOf(LLMException.class)
                .hasMessageContaining("AI completion failed after 2 attempts")
                .hasCauseInstanceOf(NullPointerException.class);
        verify(client, times(2)).complete(any(PromptData.class), anyMap());
    }

    @Test
    void testComplete_BackendErrorSentinelIsAFailureNotACompletion() throws Exception {
        // The remaining "Error: ..." sentinels must never pollute the conversation context with text
        // the model never produced -- nor be handed back to the caller as the model's answer, which
        // is what used to happen on the final attempt. The caller then parsed
        // "Error: Request failed with status 403" as a completion. Both halves of that are the same
        // judgement: this text is not model output.
        AIClient client = stubbedClient();

        when(client.complete(any(PromptData.class), anyMap()))
                .thenReturn("Error: something the backend could not do");

        completionService = answeredBy(client);

        PromptData promptData = new PromptData("system", "user", LegacyTemplate.ALPACA_SYSTEM);

        assertThatThrownBy(() -> completionService.complete(promptData, new HashMap<>()))
                .as("a backend failure must leave on the typed failure channel, not be "
                    + "returned as the model's completion")
                .isInstanceOf(LLMException.class)
                .hasMessageContaining("something the backend could not do");
        assertThat(services.session().getConversationHistory()).isEmpty();
    }

    @Test
    void testComplete_NoClientsAvailable() {
        AiConfig ai = services.settings().getAi();

        ai.setApiEndpoint("http://localhost:8012");

        // Neither client the selection can choose from is running: a mocked API client is not
        // available unless a test says so.
        completionService = answeredBy(selectingFrom(withoutALocalModel(mock(AIClient.class))));

        // Test
        PromptData promptData = new PromptData("system", "user", LegacyTemplate.ALPACA_SYSTEM);

        // Should throw exception
        // Asserted on what the message has to ACHIEVE rather than its exact wording: a caller
        // prefixes this ("Error analyzing request: ..."), so it must read as a sentence and it
        // must say what to do. Pinning the literal string is what let it stay as "No AI clients
        // available" -- correct about the internals, useless to the person reading it.
        assertThatThrownBy(() -> completionService.complete(promptData, new HashMap<>()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no AI provider is reachable")
                // Spelled for the surface the reader is on; no shell is running in a test, so
                // the remedy is the command-line form.
                .hasMessageContaining("cadet login");
    }

    /**
     * The client receives a COMPOSED prompt, not the caller's instance: the service leads the
     * system prompt with the operating principles. Asserting the composition rather than object
     * identity states what actually has to hold -- the caller's own prompts survive intact.
     */
    private static void assertComposedFrom(PromptData sent) {
        assertThat(sent.getUserPrompt()).isEqualTo("user");
        assertThat(sent.getSystemPrompt()).endsWith("system");
    }

    /** Names a model, and the address a local server for it would answer on. */
    private void aTestModel() {
        AiConfig ai = services.settings().getAi();
        ai.setApiEndpoint("http://localhost:8012");
        ai.setModel("test-model");
    }

    /**
     * Clients to choose from when no local model is running.
     *
     * @param api the API client offered, available or not as the test made it
     * @return the factory that makes them
     */
    private static AIClientFactory withoutALocalModel(AIClient api) {
        AIClientFactory factory = mock(AIClientFactory.class);
        AIClient        local   = mock(AIClient.class);
        when(factory.createLocalAIClient()).thenReturn(local);
        when(factory.createAPIClient()).thenReturn(api);
        when(local.isAvailable()).thenReturn(false);
        return factory;
    }

    /**
     * A service over these test services' settings and session, answered by {@code choice}: the
     * model's turns land in the session the assertions read, and the system prompt is led by the
     * principles the services' own templates write.
     */
    private CompletionService answeredBy(ModelChoice choice) {
        Services run = services.services();
        return new CompletionService(
                choice,
                new ModelConversation(() -> services.session().getCurrentSessionId(),
                                      turn -> services.session().addToConversationHistory(turn),
                                      new PromptAttachments()),
                new CompletionService.RequestHandling(services.settings().getAi(),
                                                      services.model().principles(),
                                                      run.metrics(), run.failures()),
                new TokenCalibration());
    }

    /** A service whose every request is answered by {@code client}, with no selection made. */
    private CompletionService answeredBy(AIClient client) {
        return answeredBy(new OneClient(client));
    }

    /**
     * The program's own selection over {@code clients}: no provider is configured, so the choice
     * is between the local and the API client the factory makes.
     */
    private ModelChoice selectingFrom(AIClientFactory clients) {
        AiConfig ai       = services.settings().getAi();
        ClientSettings         settings = new ClientSettings(
                ai, services.settings().getUi(), services.services().baseDir(),
                () -> services.session().getCurrentSessionId());
        RequestShaping         shaping  = new RequestShaping(
                new ChatTemplateRegistry(), new ImageChannel(services.directory().catalog()),
                WireKnowledge.none());
        return new ClientSelection(
                ai, new ConnectorClients(settings, services.directory().providers(), shaping,
                                         services.clock()),
                clients);
    }

    /** A client that names its model and answers as each test stubs it. */
    private static AIClient stubbedClient() {
        AIClient client = mock(AIClient.class);
        when(client.isAvailable()).thenReturn(true);
        when(client.getModelName()).thenReturn("test-api-model");
        return client;
    }

    /** Hands every request to one client, whichever model it names. */
    private record OneClient(AIClient client) implements ModelChoice {

        @Override
        public AIClient choose() {
            return client;
        }

        @Override
        public AIClient forModel(String model) {
            return client;
        }
    }
}
