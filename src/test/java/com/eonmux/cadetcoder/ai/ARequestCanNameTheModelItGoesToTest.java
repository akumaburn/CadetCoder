package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.net.ProviderExchange;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * One request has to be able to go to a model other than the one this tool is connected to.
 *
 * <h2>The defect</h2>
 *
 * <p>{@link CompletionService} held exactly one active client and every completion went to it, so nothing
 * in the tool could ask a second model anything. The harness is built to hand a stuck run over to a
 * stronger reasoner and counts the hand-offs in the record it writes, and that path could never
 * fire: there was no way to build a reasoner that asked anything but the one active model.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>Naming a client for one request changes who answers it and nothing else. The retries, the
 * measurement, the composed system prompt and the typed failures are the ones every other request
 * gets -- a second model reached through a path of its own would be a second policy, and the first
 * time the two disagreed the run would be unaccountable for what it had actually spent.</p>
 */
class ARequestCanNameTheModelItGoesToTest {

    /** The client the tool is connected to, which answers with its own name. */
    private AIClient active;
    /** Who the tool's own selection settles on: {@link #active}, or nobody when it is unreachable. */
    private AIClient connected;

    private final TestServices services = TestServices.answeredBy(new ModelChoice() {
        @Override
        public AIClient choose() {
            return connected;
        }

        @Override
        public AIClient forModel(String model) {
            return connected;
        }
    });

    @BeforeEach
    void setUp() {
        System.setProperty(CompletionService.RETRY_BACKOFF_PROPERTY, "0");
        ReportedUsage.clear();
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(CompletionService.RETRY_BACKOFF_PROPERTY);
        ReportedUsage.clear();
    }

    /**
     * Stands a {@link CompletionService} up on {@link #active}, which is reachable unless told otherwise.
     *
     * @param reachable whether the tool has a provider of its own at all
     */
    private CompletionService manager(boolean reachable) throws Exception {
        active = mock(AIClient.class);
        when(active.isAvailable()).thenReturn(reachable);
        when(active.getModelName()).thenReturn("the-active-model");
        when(active.complete(any(PromptData.class), anyMap())).thenReturn("the active model answered");
        connected = reachable ? active : null;
        return services.completions();
    }

    /** A client that is nothing to do with the tool's configuration. */
    private static AIClient answering(String said) throws Exception {
        AIClient other = mock(AIClient.class);
        when(other.getModelName()).thenReturn("the-stronger-model");
        when(other.complete(any(PromptData.class), anyMap())).thenReturn(said);
        return other;
    }

    /** The settings every completion is made with, handed over the way the program hands them over. */
    private void configured() {
        AiConfig ai = services.settings().getAi();
        ai.setApiEndpoint("http://localhost:8012");
        ai.setModel("the-active-model");
    }

    @Test
    void theClientNamedForOneRequestIsTheOneThatAnswersIt() throws Exception {
        configured();

        Completion said = manager(true).completeMeasured(answering("the stronger model answered"),
                                                         new PromptData("system", "user"));

        assertThat(said.text()).isEqualTo("the stronger model answered");
        verify(active, never()).complete(any(PromptData.class), anyMap());
    }

    @Test
    void namingNoClientStillAsksWhicheverModelThisToolIsConnectedTo() throws Exception {
        configured();

        assertThat(manager(true).completeMeasured((AIClient) null, new PromptData("system", "user")).text())
                .isEqualTo("the active model answered");
    }

    @Test
    void whatTheOtherModelSaidIsMeasuredTheSameWayEverythingElseIs() throws Exception {
        configured();

        Completion said = manager(true).completeMeasured(answering("an answer"),
                                                         new PromptData("system", "user"));

        assertThat(said.tokensIn()).isPositive();
        assertThat(said.tokensOut()).isPositive();
    }

    @Test
    void aRequestThatBroughtItsOwnModelDoesNotNeedTheToolToBeConnectedToOne() throws Exception {
        configured();

        assertThat(manager(false).completeMeasured(answering("an answer"),
                                                   new PromptData("system", "user")).text())
                .isEqualTo("an answer");
    }

    @Test
    void aNamedModelThatFailsEndsTheRequestRatherThanFallingBackToTheActiveOne() throws Exception {
        configured();

        AIClient broken = mock(AIClient.class);
        when(broken.getModelName()).thenReturn("the-stronger-model");
        when(broken.complete(any(PromptData.class), anyMap()))
                .thenThrow(new LLMException(LLMException.Kind.AUTH,
                                            "the stronger model is not reachable",
                                            ProviderExchange.to("test", "the-stronger-model", null)
                                                            .answered(401, null),
                                            null));

        CompletionService manager = manager(true);
        assertThatThrownBy(() -> manager.completeMeasured(broken, new PromptData("s", "u")))
                .isInstanceOf(LLMException.class);
        verify(active, never()).complete(any(PromptData.class), anyMap());
    }
}
