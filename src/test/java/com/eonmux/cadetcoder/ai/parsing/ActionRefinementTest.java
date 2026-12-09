package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.testing.ManualTicker;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ActionRefinementTest {

    /** The strategy a refined reply is read by and credited to. */
    private static final ActionBlockParser BLOCKS = new ActionBlockParser(ManualTicker.standing());

    private static final String ROOT = Paths.get("/work/project").toString();

    @Test
    void anExplicitlyRelativePathIsResolvedAgainstTheWorkingDirectory() {
        ParsedResponse refined = refine(new ParsedAction.Builder("read").addParameter("file_path", "./src/A.java").build(),
                                        context("read it"));

        assertThat(refined.getFirstAction().getFilePath())
            .isEqualTo(Paths.get(ROOT, "./src/A.java").normalize().toString());
    }

    @Test
    void aBareNameIsLeftAlone() {
        ParsedResponse refined = refine(new ParsedAction.Builder("read").addParameter("file_path", "A.java").build(),
                                        context("read it"));

        assertThat(refined.getFirstAction().getFilePath()).isEqualTo("A.java");
    }

    @Test
    void anEmptyPathIsInferredFromTheRequest() {
        ParsedAction needsPath = new ParsedAction.Builder("read")
            .addParameter("file_path", "")
            .setReasoning("read")
            .setConfidence(0.8)
            .setValidation(ParsedAction.ValidationResult.REQUIRES_INFERENCE, "needs a path")
            .build();

        ParsedAction refined = refine(needsPath, context("please read config/app.yaml")).getFirstAction();

        assertThat(refined.getFilePath()).isEqualTo("config/app.yaml");
        assertThat(refined.getValidation()).isEqualTo(ParsedAction.ValidationResult.VALID);
        assertThat(refined.getReasoning()).isEqualTo("read [Parameters inferred]");
        assertThat(refined.getConfidence()).isCloseTo(0.72, within(1e-9));
    }

    @Test
    void aMissingSearchPatternIsInferredFromTheRequest() {
        ParsedAction needsPattern = new ParsedAction.Builder("grep")
            .setValidation(ParsedAction.ValidationResult.REQUIRES_INFERENCE, "needs a pattern")
            .build();

        ParsedAction refined = refine(needsPattern, context("find every todo")).getFirstAction();

        assertThat(refined.getParameters()).containsEntry("pattern", "TODO|FIXME");
    }

    @Test
    void anActionWithNothingToInferIsKeptAsItIs() {
        ParsedAction nothing = new ParsedAction.Builder("grep")
            .setValidation(ParsedAction.ValidationResult.REQUIRES_INFERENCE, "needs a pattern")
            .build();

        ParsedAction refined = refine(nothing, context("hm")).getFirstAction();

        assertThat(refined.getValidation()).isEqualTo(ParsedAction.ValidationResult.REQUIRES_INFERENCE);
    }

    @Test
    void theResultIsMarkedAsPostProcessed() {
        ParsedResponse refined = refine(new ParsedAction.Builder("ls").build(), context("list"));

        assertThat(refined.getMetadata()).containsEntry("post_processed", true)
                                         .containsEntry("strategy_used",
                                                        BLOCKS.getStrategyName());
    }

    private static ParsingContext context(String request) {
        return new ParsingContext.Builder(request).workingDirectory(ROOT).build();
    }

    private static ParsedResponse refine(ParsedAction action, ParsingContext context) {
        ParsedResponse result = new ParsedResponse.Builder(ParsedResponse.ParseResult.SUCCESS,
                                                           ParsedResponse.ParsingStrategy.ACTION_BLOCK, "reply")
            .addAction(action)
            .build();
        return ActionRefinement.refined(result, context, BLOCKS);
    }
}
