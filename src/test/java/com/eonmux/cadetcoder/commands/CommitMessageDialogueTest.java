package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.AIClient;
import com.eonmux.cadetcoder.ai.ModelChoice;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

public class CommitMessageDialogueTest {

    private static final StepResult PROCEEDED = StepResult.success("proceeded", new HashMap<>());

    /** Who answers when no provider is configured or reachable: nobody. */
    private static final ModelChoice NO_PROVIDER = new ModelChoice() {
        @Override
        public AIClient choose() {
            return null;
        }

        @Override
        public AIClient forModel(String model) {
            return null;
        }
    };

    private final CommitMessageDialogue dialogue = dialogueAnsweredBy(
            StubbedProvider.answering("chore: no suggestion was asked for"));
    private final Map<String, Object>   context  = new HashMap<>();
    private final Supplier<StepResult>  proceed  = () -> PROCEEDED;
    private       TestOutputCapture     output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    /** A dialogue whose requests for a suggestion {@code model} answers. */
    private static CommitMessageDialogue dialogueAnsweredBy(ModelChoice model) {
        return new CommitMessageDialogue(TestServices.answeredBy(model).completions());
    }

    @Test
    public void theStatusIsShownWithAnOfferToSuggest() {
        context.put("status", "Ready to commit");

        StepResult result = dialogue.showStatus(context);

        assertThat(output.getAllOutput()).contains("Ready to commit");
        assertThat(result.getNextPrompt()).contains("suggest a commit message");
        assertThat(context).containsEntry("step", "suggest_message");
    }

    @Test
    public void decliningTheSuggestionAsksForAMessage() {
        StepResult result = dialogue.suggest(context, "no");

        assertThat(result.getNextPrompt()).isEqualTo("Please provide a commit message:");
        assertThat(context).containsEntry("step", "get_message");
    }

    @Test
    public void acceptingTheOfferShowsTheModelsSuggestion() {
        CommitMessageDialogue suggesting = dialogueAnsweredBy(
                StubbedProvider.answering("fix: handle empty input"));

        StepResult result = suggesting.suggest(context, "yes please");

        assertThat(result.getOutput()).isEqualTo("Suggested commit message:\nfix: handle empty input");
        assertThat(context).containsEntry("step", "review_suggestion");
    }

    @Test
    public void anUnreachableModelFallsBackToAskingForAMessage() {
        CommitMessageDialogue suggesting = dialogueAnsweredBy(NO_PROVIDER);

        StepResult result = suggesting.suggest(context, "yes");

        assertThat(output.getAllOutput())
                .contains("Could not generate suggestion: no AI provider is reachable");
        assertThat(result.getNextPrompt()).isEqualTo("Please provide a commit message:");
    }

    @Test
    public void takingTheSuggestionMakesItTheMessageAndProceeds() {
        context.put("suggestedMessage", "docs: update README");

        StepResult result = dialogue.review(context, "Yes", proceed);

        assertThat(result).isSameAs(PROCEEDED);
        assertThat(context).containsEntry("commitMessage", "docs: update README")
                           .containsEntry("step", "check_staging");
    }

    @Test
    public void choosingToEditAsksForTheEditedMessage() {
        StepResult result = dialogue.review(context, "edit", proceed);

        assertThat(result.getNextPrompt()).isEqualTo("Please provide your edited version of the commit message:");
        assertThat(context).containsEntry("step", "edit_suggestion");
    }

    @Test
    public void refusingTheSuggestionAsksForAMessage() {
        StepResult result = dialogue.review(context, "no", proceed);

        assertThat(context).containsEntry("step", "get_message");
        assertThat(result.isComplete()).isFalse();
    }

    @Test
    public void noVerdictCancels() {
        StepResult result = dialogue.review(context, null, proceed);

        assertThat(result.getOutput()).isEqualTo("No response provided for commit-message review, cancelled");
    }

    @Test
    public void aTypedMessageIsTrimmedAndProceeds() {
        StepResult result = dialogue.take(context, "  feat: add login  ", proceed);

        assertThat(result).isSameAs(PROCEEDED);
        assertThat(context).containsEntry("commitMessage", "feat: add login");
    }

    @Test
    public void aBlankMessageCancels() {
        StepResult result = dialogue.take(context, "   ", proceed);

        assertThat(result.getOutput()).isEqualTo("No commit message provided, cancelled");
        assertThat(context).doesNotContainKey("commitMessage");
    }
}
