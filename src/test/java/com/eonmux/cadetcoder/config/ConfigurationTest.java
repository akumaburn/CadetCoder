package com.eonmux.cadetcoder.config;

import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test class for Configuration
 */
public class ConfigurationTest {

    private Configuration config;

    @Before
    public void setUp() {
        config = new Configuration();
    }

    @Test
    public void testDefaultConfiguration() {
        // The default is "<user.home>/.cadet", the directory a configuration made without a home
        // is given; asserted against that directory rather than a literal.
        assertThat(config.getBaseDir()).isEqualTo(CadetHome.ofUser().toString());
        assertThat(config.getAi()).isNotNull();
        assertThat(config.getContext()).isNotNull();
        assertThat(config.getIndexing()).isNotNull();
        assertThat(config.getGit()).isNotNull();
        assertThat(config.getUi()).isNotNull();
        assertThat(config.getPerformance()).isNotNull();
        assertThat(config.getSecurity()).isNotNull();
        assertThat(config.getLogging()).isNotNull();
    }

    @Test
    public void testSecurityConfig_ShipsConfinedToTheProjectWithTheModelDeciding() {
        SecurityConfig security = config.getSecurity();

        assertThat(security.isAllowOutsideProject()).isFalse();
        assertThat(security.getCommandApproval()).isEqualTo("auto");
        assertThat(security.isRequireConfirmation()).isTrue();
        assertThat(security.isAllowRemoteExecution()).isFalse();
    }

    @Test
    public void testSetBaseDir() {
        config.setBaseDir("/custom/path");
        assertThat(config.getBaseDir()).isEqualTo("/custom/path");
    }

    @Test
    public void testAiConfig_Defaults() {
        AiConfig aiConfig = config.getAi();

        assertThat(aiConfig.getApiEndpoint()).isEqualTo("https://api.openai.com/v1");
        assertThat(aiConfig.getLocalEndpoint()).isEqualTo("http://localhost:8012");
        assertThat(aiConfig.getModel()).isEqualTo("o1-mini");
        assertThat(aiConfig.getLocalModel()).isEqualTo("llama3-8b-q4");
        assertThat(aiConfig.getApiKey()).isEmpty();
        assertThat(aiConfig.getTemperature()).isEqualTo(0.7f);
        // Zero means no ceiling is asked for; see net/OutputBudget.
        assertThat(aiConfig.getMaxTokens()).isEqualTo(0);
        // Nothing streams, so this is the whole generation rather than a wait for the first byte.
        // At 60 a reasoning model on a large prompt was cut off mid-answer.
        assertThat(aiConfig.getCompletionTimeoutSeconds()).isEqualTo(300);
        assertThat(aiConfig.getChatTemplate()).isEqualTo("chatml");
    }

    @Test
    public void testAiConfig_OpenRouter() {
        ConfigOverrides.apply(config, "ai.provider", "openrouter");

        assertThat(config.getAi().getProvider()).isEqualTo("openrouter");
    }

    @Test
    public void testContextConfig_Defaults() {
        ContextConfig contextConfig = config.getContext();

        assertThat(contextConfig.getMaxFiles()).isEqualTo(10);
        assertThat(contextConfig.getMaxLinesPerFile()).isEqualTo(500);
        assertThat(contextConfig.getPriorityFiles()).isEmpty();
    }

    @Test
    public void testIndexingConfig_Defaults() {
        IndexingConfig indexingConfig = config.getIndexing();

        assertThat(indexingConfig.isEnabled()).isTrue();
        assertThat(indexingConfig.getIndexLocation()).isEqualTo(".cadet/index");
        // Derived from the shared project-walk rule rather than written out again: this
        // assertion was four names long and the walk knew eight, which is how bundles under
        // dist/ and out/ came to be indexed and served to the model as project sources.
        assertThat(indexingConfig.getExcludePatterns())
                .containsExactlyInAnyOrderElementsOf(
                        com.eonmux.cadetcoder.util.ProjectTreeWalk.buildOutputDirectories());
        assertThat(indexingConfig.getRefreshIntervalMinutes()).isEqualTo(60);
    }

    @Test
    public void testGitConfig_Defaults() {
        GitConfig gitConfig = config.getGit();

        assertThat(gitConfig.isEnabled()).isTrue();
        assertThat(gitConfig.isAutoCommitEnabled()).isFalse();
        assertThat(gitConfig.getCommitMessageTemplate()).isEqualTo("Auto-commit on {date}");
        assertThat(gitConfig.getCommitTrigger()).isEqualTo("onChange");
    }

    @Test
    public void testGitConfig_Setters() {
        GitConfig gitConfig = config.getGit();

        gitConfig.setEnabled(false);
        gitConfig.setAutoCommitEnabled(true);
        gitConfig.setCommitMessageTemplate("Custom message");
        gitConfig.setCommitTrigger("onInterval");
        gitConfig.setIncludeBranches(true);
        gitConfig.setIncludeCommitHistory(true);
        gitConfig.setMaxCommitHistory(20);

        assertThat(gitConfig.isEnabled()).isFalse();
        assertThat(gitConfig.isAutoCommitEnabled()).isTrue();
        assertThat(gitConfig.getCommitMessageTemplate()).isEqualTo("Custom message");
        assertThat(gitConfig.getCommitTrigger()).isEqualTo("onInterval");
        assertThat(gitConfig.isIncludeBranches()).isTrue();
        assertThat(gitConfig.isIncludeCommitHistory()).isTrue();
        assertThat(gitConfig.getMaxCommitHistory()).isEqualTo(20);
    }

    @Test
    public void testConfiguration_SetAllConfigs() {
        AiConfig newAiConfig = new AiConfig();
        newAiConfig.setModel("custom-model");
        config.setAi(newAiConfig);
        assertThat(config.getAi().getModel()).isEqualTo("custom-model");

        ContextConfig newContextConfig = new ContextConfig();
        newContextConfig.setMaxFiles(20);
        config.setContext(newContextConfig);
        assertThat(config.getContext().getMaxFiles()).isEqualTo(20);

        IndexingConfig newIndexingConfig = new IndexingConfig();
        newIndexingConfig.setEnabled(false);
        config.setIndexing(newIndexingConfig);
        assertThat(config.getIndexing().isEnabled()).isFalse();

        GitConfig newGitConfig = new GitConfig();
        newGitConfig.setAutoCommitEnabled(true);
        config.setGit(newGitConfig);
        assertThat(config.getGit().isAutoCommitEnabled()).isTrue();

        UiConfig newUiConfig = new UiConfig();
        newUiConfig.setColorEnabled(false);
        config.setUi(newUiConfig);
        assertThat(config.getUi().isColorEnabled()).isFalse();

        PerformanceConfig newPerfConfig = new PerformanceConfig();
        newPerfConfig.setThreads(8);
        config.setPerformance(newPerfConfig);
        assertThat(config.getPerformance().getThreads()).isEqualTo(8);

        SecurityConfig newSecurityConfig = new SecurityConfig();
        newSecurityConfig.setReadOnlyMode(true);
        config.setSecurity(newSecurityConfig);
        assertThat(config.getSecurity().isReadOnlyMode()).isTrue();

        LoggingConfig newLoggingConfig = new LoggingConfig();
        newLoggingConfig.setLevel("DEBUG");
        config.setLogging(newLoggingConfig);
        assertThat(config.getLogging().getLevel()).isEqualTo("DEBUG");
    }
}