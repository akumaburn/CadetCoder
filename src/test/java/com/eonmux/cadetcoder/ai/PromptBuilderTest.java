package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.templates.LegacyTemplate;

import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ContextConfig;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class PromptBuilderTest {
    /** The ratios the prompts are measured with, which a test teaches as a provider would. */
    private final TokenCalibration       calibration = new TokenCalibration();
    private final AiConfig ai          = new AiConfig();
    private final PromptSettings         settings    = settingsOver(ai, calibration);

    private PromptBuilder builder;

    @BeforeEach
    void setUp() {
        ai.setMaxTokens(4096);
        builder = new PromptBuilder("analyze", settings);
    }

    /**
     * The settings of new services, with the AI settings given in place of their own and prompts
     * measured with the ratios given.
     *
     * <p>The catalog is pinned empty, so the budget a builder starts with is the window assumed
     * for a model nobody describes rather than whatever models.dev publishes today; the tests that
     * are about the budget set one of their own.</p>
     *
     * @param ai          the AI settings the prompts are built under
     * @param calibration the ratios of characters to tokens the prompts are measured with
     * @return the settings
     */
    private static PromptSettings settingsOver(AiConfig ai,
                                               TokenCalibration calibration) {
        TestServices services = TestServices.create();
        PinnedCatalog.pin(services.services().baseDir(), Map.of());
        ModelAccess  model  = services.model();
        PromptBudget budget = new PromptBudget(model.budget().window(), model.budget().output(),
                                               new PromptSize(calibration));
        return new PromptSettings(new ModelAccess(ai, model.completions(), model.prompts(), budget),
                                  new ContextConfig(), services.project());
    }

    @Test
    void testConstructor() {
        PromptBuilder pb = new PromptBuilder("explain", settings);
        assertThat(pb).isNotNull();
    }

    @Test
    void testConstructorWithCustomPrompts() {
        PromptBuilder pb = new PromptBuilder("custom", "Custom system prompt", "Custom reminder", settings);
        assertThat(pb).isNotNull();
    }

    @Test
    void testAddCodeFile() {
        builder.addCodeFile("Test.java", "public class Test {}");

        PromptData promptData = builder.buildCompletePromptData("test request");
        String     userPrompt = promptData.getUserPrompt();

        assertThat(userPrompt).contains("File: Test.java");
        assertThat(userPrompt).contains("public class Test {}");
    }

    @Test
    void testAddContextFile() {
        builder.addContextFile("Context.java", "public class Context {}");

        PromptData promptData = builder.buildCompletePromptData("test request");
        String     userPrompt = promptData.getUserPrompt();

        assertThat(userPrompt).contains("File: Context.java");
        assertThat(userPrompt).contains("public class Context {}");
    }

    @Test
    void testSetParameter() {
        builder.setParameter("key1", "value1");
        builder.setParameter("key2", 123);

        // Parameters are used internally for template substitution
        PromptData promptData = builder.buildCompletePromptData("test");
        assertThat(promptData).isNotNull();
    }

    @Test
    void testSetTokenBudget() {
        builder.setTokenBudget(2048);

        // Token budget affects internal allocation
        PromptData promptData = builder.buildCompletePromptData("test");
        assertThat(promptData).isNotNull();
    }

    @Test
    void testAddUserDialogue() {
        builder.addUserDialogue("User question");

        String builtPrompt = builder.build();

        assertThat(builtPrompt).contains("User question");
    }

    @Test
    void testAddSystemDialogue() {
        builder.addSystemDialogue("System info");

        String builtPrompt = builder.build();
        // System messages are included
        assertThat(builtPrompt).isNotNull();
    }

    @Test
    void testBuild_AnalyzeCommand() {
        builder.addCodeFile("Analyze.java", "public class Analyze { }");

        PromptData promptData = builder.buildCompletePromptData("analyze this");

        assertThat(promptData.getSystemPrompt()).contains("expert software engineer analyzing code");
        assertThat(promptData.getUserPrompt()).contains("Analyze.java");
    }

    @Test
    void testBuild_ExplainCommand() {
        PromptBuilder explainBuilder = new PromptBuilder("explain", settings);
        explainBuilder.addCodeFile("Explain.java", "public class Explain { }");

        PromptData promptData = explainBuilder.buildCompletePromptData("explain this");

        assertThat(promptData.getSystemPrompt()).contains("expert software engineer explaining code");
    }

    @Test
    void testBuild_SuggestCommand() {
        PromptBuilder suggestBuilder = new PromptBuilder("suggest", settings);
        suggestBuilder.addCodeFile("Suggest.java", "public class Suggest { }");

        PromptData promptData = suggestBuilder.buildCompletePromptData("suggest improvements");

        assertThat(promptData.getSystemPrompt()).contains("expert software engineer suggesting improvements");
    }

    @Test
    void testBuild_RefactorCommand() {
        PromptBuilder refactorBuilder = new PromptBuilder("refactor", settings);
        refactorBuilder.addCodeFile("Refactor.java", "public class Refactor { }");

        PromptData promptData = refactorBuilder.buildCompletePromptData("refactor this");

        assertThat(promptData.getSystemPrompt()).contains("expert software engineer refactoring code");
    }

    @Test
    void testBuild_EditCommand() {
        PromptBuilder editBuilder = new PromptBuilder("edit", settings);
        editBuilder.setParameter("projectName", "TestProject");
        editBuilder.setParameter("currentFiles", "Main.java");
        editBuilder.setParameter("lastCommitMessage", "Initial commit");

        PromptData promptData = editBuilder.buildCompletePromptData("edit this");

        assertThat(promptData.getSystemPrompt()).contains("Java expert");
    }

    @Test
    void testBuild_UnknownCommand() {
        PromptBuilder unknownBuilder = new PromptBuilder("unknown", settings);
        unknownBuilder.addCodeFile("Unknown.java", "public class Unknown { }");

        PromptData promptData = unknownBuilder.buildCompletePromptData("unknown request");

        // Should use default system prompt
        assertThat(promptData.getSystemPrompt()).contains("You are an expert software engineer helping with code");
    }

    @Test
    void testBuild_WithChatTemplate() {
        ai.setChatTemplate("test-template");

        builder.addCodeFile("Test.java", "code");
        PromptData promptData = builder.buildCompletePromptData("test");

        // Verify we got a PromptData with the template name
        assertThat(promptData.getChatTemplateName()).isEqualTo("test-template");
    }

    @Test
    void testBuild_MultipleFilesAndMessages() {
        builder.addCodeFile("File1.java", "class File1 {}")
               .addCodeFile("File2.java", "class File2 {}")
               .addContextFile("Context.java", "class Context {}")
               .withContext("Test context")
               .addUserDialogue("Please analyze these files")
               .addSystemDialogue("Additional context");

        PromptData promptData = builder.buildCompletePromptData("analyze request");
        String     userPrompt = promptData.getUserPrompt();

        assertThat(userPrompt).contains("File1.java");
        assertThat(userPrompt).contains("File2.java");
        assertThat(userPrompt).contains("Context.java");
        assertThat(userPrompt).contains("analyze request");
    }

    @Test
    void testTemplate() {
        LegacyTemplate template = LegacyTemplate.CHATML;
        assertThat(template).isEqualTo(LegacyTemplate.CHATML);
    }

    @Test
    void testBuildWithTemplate() {
        builder.withContext("Test context")
               .addUserDialogue("User message")
               .usingTemplate(LegacyTemplate.CHATML);

        String result = builder.build();

        assertThat(result).contains("<|im_start|>system");
        assertThat(result).contains("Test context");
        assertThat(result).contains("<|im_start|>user");
        assertThat(result).contains("User message");
    }

    @Test
    void testPrepareInput() {
        builder.usingTemplate(LegacyTemplate.CHATML);
        String prepared = builder.prepareInput("test input");

        assertThat(prepared).contains("<|im_start|>user");
        assertThat(prepared).contains("test input");
        assertThat(prepared).contains("<|im_end|><|im_start|>assistant");
    }

    @Test
    void testBuildPrompt() {
        String result = builder.addCodeFile("Named.java", "class Named {}")
                               .buildPrompt("edit request", "file content");

        assertThat(result).contains("edit request");
        assertThat(result).contains("class Named {}");
        assertThat(result).contains("file content");
    }

    @Test
    void testEquals() {
        PromptBuilder pb1 = new PromptBuilder("analyze", settings).withContext("context");
        PromptBuilder pb2 = new PromptBuilder("analyze", settings).withContext("context");
        PromptBuilder pb3 = new PromptBuilder("analyze", settings).withContext("different");

        assertThat(pb1).isEqualTo(pb2);
        assertThat(pb1).isNotEqualTo(pb3);
    }

    @Test
    void testCompareTo() {
        PromptBuilder pb1 = new PromptBuilder("analyze", settings).withContext("a");
        PromptBuilder pb2 = new PromptBuilder("analyze", settings).withContext("b");
        PromptBuilder pb3 = new PromptBuilder("analyze", settings);

        assertThat(pb1.compareTo(pb2)).isLessThan(0);
        assertThat(pb2.compareTo(pb1)).isGreaterThan(0);
        assertThat(pb1.compareTo(pb1)).isEqualTo(0);
        assertThat(pb3.compareTo(pb1)).isLessThan(0);
    }

    @Test
    void projectContextCannotCrowdOutTheCodeTheUserAskedAbout() {
        // The context is appended before the files, so an oversized one does not merely take space --
        // it pushes the files past the budget and they are dropped, leaving a prompt that describes
        // the project and contains none of its code. This repository's own CADET.md reached the size
        // of the entire budget, which is how the failure was found.
        PromptBuilder builder = new PromptBuilder("analyze", settings)
                .setTokenBudget(4096)
                .addCodeFile("Subject.java", "class Subject { int answer() { return 42; } }");

        String userPrompt = builder.buildCompletePromptData("analyze this").getUserPrompt();

        assertThat(userPrompt).contains("Subject.java");
        assertThat(userPrompt).contains("analyze this");
    }

    /**
     * The budget is the model's, so the prompt is measured in the model's own tokens.
     *
     * <p>At four characters per token this prompt fits, and at the two the provider counted it does
     * not; sent whole, the provider would refuse it.</p>
     */
    @Test
    void aPromptIsCutToTheBudgetInTheModelsOwnTokens() {
        PromptBuilder        builder    = new PromptBuilder("analyze", settings)
                .addCodeFile("Subject.java", "int answer = 42;\n".repeat(160));
        SystemPromptProvider principles = settings.model().principles();
        PromptSize           size       = settings.model().budget().size();
        // At two characters per token the system half doubles, and the user half is left about
        // 1,000 tokens either way the ratio goes.
        int system = size.tokens(ai, principles.compose(builder.buildSystemPrompt()));
        int budget = 2 * system + 1_000;
        builder.setTokenBudget(budget);
        assertThat(builder.buildCompletePromptData("analyze this").getUserPrompt())
                .doesNotContain("[Content truncated to fit token budget]");

        calibration.observe(PromptSize.configuredModel(ai), 20_000, 10_000);
        String cut = builder.buildCompletePromptData("analyze this").getUserPrompt();

        assertThat(cut).contains("[Content truncated to fit token budget]");
        int systemThen = size.tokens(ai, principles.compose(builder.buildSystemPrompt()));
        assertThat(systemThen + size.tokens(ai, cut))
                .as("the whole prompt, system half included, within the budget and the note")
                .isLessThanOrEqualTo(budget + 30);
    }
    /** A budget the system half has used up still sends the request, rather than nothing. */
    @Test
    void theRequestIsKeptWhenTheBudgetHasNoRoomForIt() {
        PromptBuilder builder = new PromptBuilder("analyze", settings)
                .setTokenBudget(1)
                .addCodeFile("Subject.java", "int answer = 42;\n".repeat(160));

        String cut = builder.buildCompletePromptData("explain the answer field").getUserPrompt();

        assertThat(cut).contains("explain the answer field");
        assertThat(cut).contains("[Content truncated to fit token budget]");
        assertThat(cut).doesNotContain("int answer = 42;");
    }

    /** Whether a file reached the model whole is asked of the prompt that was built. */
    @Test
    void aFileIsShownWholeOnlyWhenNothingCutIt() {
        PromptBuilder roomy = new PromptBuilder("analyze", settings).setTokenBudget(1_000_000)
                .addCodeFile("Small.java", "class Small {}");
        String whole = roomy.buildPrompt("look", null);
        assertThat(roomy.hasCodeFile("Small.java")).isTrue();
        assertThat(roomy.showsWhole("Small.java", whole)).isTrue();

        PromptBuilder tight = new PromptBuilder("analyze", settings).setTokenBudget(1)
                .addCodeFile("Big.java", "int answer = 42;\n".repeat(160));
        String cut = tight.buildPrompt("look", null);
        assertThat(tight.showsWhole("Big.java", cut))
                .as("the budget cut the file, so the model did not see all of it")
                .isFalse();
        assertThat(tight.showsWhole("Unknown.java", cut)).isFalse();
    }
}
