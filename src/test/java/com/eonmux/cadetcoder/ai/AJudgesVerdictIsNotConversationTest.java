package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What an internal judge says stays out of the session conversation.
 *
 * <p><b>The defect, from a real session</b>: with {@code security.commandApproval} on {@code auto},
 * the safety gate is a model call, and so is the stand-in that answers a command's yes-or-no
 * questions on the user's behalf. Both were answered through the ordinary completion path, which
 * files every response into the session conversation as a turn of the model -- so one real session
 * carried ten of those verdicts among sixty-one entries: "AI: ALLOW: Read-only git command...",
 * "AI: ANSWER: yes BECAUSE ...". Indistinguishable from things its own model had said, and a
 * resumed run was handed them as its own prior words.</p>
 *
 * <p><b>What is locked here</b>: that a judge's reply reaches its caller and does not reach the
 * conversation history; that the ordinary path still records, so the fix cannot silence the
 * conversation model itself; and that the suppression is thread-scoped, since a judge answering on
 * a worker's thread must not silence another thread's recording.</p>
 */
public class AJudgesVerdictIsNotConversationTest {

    private TestServices services;

    @Before
    public void startFromAnEmptyConversation() {
        // New services keep their session under a base directory of their own and hand it to the
        // completions, so what is asserted here is the delta of each call from a conversation that
        // has recorded nothing.
        services = TestServices.create();
    }

    private static AIClient clientThatAnswers(String reply) throws Exception {
        AIClient client = mock(AIClient.class);
        when(client.complete(any(PromptData.class), anyMap())).thenReturn(reply);
        when(client.isAvailable()).thenReturn(true);
        Mockito.lenient().when(client.deliversImages(any(PromptData.class))).thenReturn(false);
        return client;
    }

    private List<String> history() {
        return services.session().getConversationHistory();
    }

    @Test
    public void aJudgesReplyIsAnsweredButNotRecorded() throws Exception {
        AIClient judge = clientThatAnswers("ALLOW: Read-only git command that lists history.");

        String reply = services.completions().completeUnrecorded(
                judge, new PromptData("be the safety gate", "git log --oneline"));

        assertThat(reply).isEqualTo("ALLOW: Read-only git command that lists history.");
        assertThat(history()).as("the verdict is nobody's conversational turn").isEmpty();
    }

    @Test
    public void theOrdinaryPathStillRecordsTheConversationModel() throws Exception {
        AIClient model = clientThatAnswers("The model's actual answer.");

        services.completions().completeMeasured(model, new PromptData("s", "u"));

        assertThat(history()).containsExactly("AI: The model's actual answer.");
    }

    @Test
    public void silencingOneThreadDoesNotSilenceAnother() throws Exception {
        AIClient judge = clientThatAnswers("ALLOW: fine.");
        AIClient model = clientThatAnswers("The model's actual answer.");

        Thread judgeThread = new Thread(() -> {
            try {
                services.completions().completeUnrecorded(
                        judge, new PromptData("be the safety gate", "git status"));
            } catch (RuntimeException failedOnItsOwnThread) {
                // The judge's failure is the judge's; what this test watches is the recording.
            }
        });
        judgeThread.start();
        judgeThread.join();

        services.completions().completeMeasured(model, new PromptData("s", "u"));

        assertThat(history())
                .as("a judge on its own thread silences only itself")
                .containsExactly("AI: The model's actual answer.");
    }
}
