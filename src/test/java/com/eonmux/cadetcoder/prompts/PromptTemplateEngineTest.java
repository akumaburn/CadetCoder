package com.eonmux.cadetcoder.prompts;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

/**
 * Test class for PromptTemplateEngine
 */
public class PromptTemplateEngineTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        outputCapture = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        outputCapture.restore();
    }

    /** @return an engine over a base directory of its own, which holds no prompt of the user's */
    private PromptTemplateEngine engine() {
        try {
            return new PromptTemplateEngine(tempFolder.newFolder("test-config").toPath());
        } catch (IOException e) {
            return fail("Failed to create temp directory");
        }
    }

    @Test
    public void testGetPrompt_WithVariableSubstitution() {
        PromptTemplateEngine engine = engine();

        Map<String, String> variables = new HashMap<>();
        variables.put("user_input", "test input");
        variables.put("context", "test context");

        String prompt = engine.getPrompt("test-template", variables);

        assertThat(prompt).isNotNull();
        assertThat(prompt).contains("test-template");
    }

    @Test
    public void testGetPrompt_NoVariables() {
        PromptTemplateEngine engine = engine();

        String prompt = engine.getPrompt("test-template", null);

        assertThat(prompt).isNotNull();
        assertThat(prompt).contains("test-template");
    }

    @Test
    public void testGetRawPrompt() {
        PromptTemplateEngine engine = engine();

        String rawPrompt = engine.getRawPrompt("test-template");

        assertThat(rawPrompt).isNotNull();
        assertThat(rawPrompt).contains("test-template");
    }

    @Test
    public void testLoadUserOverride() throws IOException {
        Path baseDir = tempFolder.newFolder("test-config").toPath();

        // Create user prompt directory and file
        Path promptsDir = baseDir.resolve("prompts");
        Files.createDirectories(promptsDir);

        String userPromptContent = """
                                   {
                                       "name": "custom-prompt",
                                       "version": "1.0", 
                                       "content": "This is a custom user prompt with {{variable}}"
                                   }
                                   """;

        Files.writeString(promptsDir.resolve("custom-prompt.json"), userPromptContent);

        PromptTemplateEngine engine = new PromptTemplateEngine(baseDir);

        Map<String, String> variables = new HashMap<>();
        variables.put("variable", "test value");

        String prompt = engine.getPrompt("custom-prompt", variables);

        assertThat(prompt).contains("This is a custom user prompt with test value");
    }

    @Test
    public void testVariableSubstitution() {
        PromptTemplateEngine engine = engine();

        // Create a test template with variables
        String              testTemplate = "Hello {{name}}, welcome to {{place}}! Your score is {{score}}.";
        Map<String, String> variables    = new HashMap<>();
        variables.put("name", "Alice");
        variables.put("place", "CadetCoder");
        variables.put("score", "100");

        // Use reflection to test substituteVariables method
        try {
            java.lang.reflect.Method method = PromptTemplateEngine.class.getDeclaredMethod(
                    "substituteVariables", String.class, Map.class);
            method.setAccessible(true);

            String result = (String) method.invoke(engine, testTemplate, variables);

            assertThat(result).isEqualTo("Hello Alice, welcome to CadetCoder! Your score is 100.");
        } catch (Exception e) {
            fail("Failed to test variable substitution: " + e.getMessage());
        }
    }

    @Test
    public void testVariableSubstitution_UnknownVariable() {
        PromptTemplateEngine engine = engine();

        String              testTemplate = "Hello {{name}}, your {{unknown}} variable.";
        Map<String, String> variables    = new HashMap<>();
        variables.put("name", "Alice");

        try {
            java.lang.reflect.Method method = PromptTemplateEngine.class.getDeclaredMethod(
                    "substituteVariables", String.class, Map.class);
            method.setAccessible(true);

            String result = (String) method.invoke(engine, testTemplate, variables);

            assertThat(result).isEqualTo("Hello Alice, your {{unknown}} variable.");
        } catch (Exception e) {
            fail("Failed to test variable substitution: " + e.getMessage());
        }
    }

    @Test
    public void testClearCache() {
        PromptTemplateEngine engine = engine();

        // Load a prompt to populate cache
        engine.getRawPrompt("test-template");

        // Clear cache should not throw exception
        engine.clearCache();

        // ... and should print NOTHING. This used to assert that the console said "Prompt
        // template cache cleared", which it only did as a side effect of the engine's logger
        // going through SLF4J's console appender -- as "[INFO] PromptTemplateEngine - ...",
        // naming the Java class. The user-facing sentence belongs to the command that asked for
        // the reload (PromptCommand.reloadPrompts prints it), and having both meant the same
        // fact was reported twice, in two different shapes.
        assertThat(outputCapture.getAllOutput()).doesNotContain("Prompt template cache cleared");
    }

    @Test
    public void testListAvailablePrompts() {
        PromptTemplateEngine engine = engine();

        Map<String, String> prompts = engine.listAvailablePrompts();

        assertThat(prompts).isNotEmpty();
        assertThat(prompts).containsKey("chat");
        assertThat(prompts).containsKey("edit");
        assertThat(prompts).containsKey("analyze");
        assertThat(prompts.get("chat")).isEqualTo("default");
    }

    @Test
    public void testSaveCustomPrompt() throws IOException {
        Path baseDir = tempFolder.newFolder("test-config").toPath();

        PromptTemplateEngine engine = new PromptTemplateEngine(baseDir);

        Map<String, String> metadata = new HashMap<>();
        metadata.put("author", "test user");
        metadata.put("description", "test prompt");

        engine.saveCustomPrompt("my-custom-prompt", "This is my custom prompt template", metadata);

        // Verify file was created
        Path promptFile = baseDir.resolve("prompts").resolve("my-custom-prompt.json");
        assertThat(Files.exists(promptFile)).isTrue();

        String content = Files.readString(promptFile);
        assertThat(content).contains("my-custom-prompt");
        assertThat(content).contains("This is my custom prompt template");
        assertThat(content).contains("test user");
    }

    @Test
    public void testSaveCustomPrompt_NoMetadata() throws IOException {
        Path baseDir = tempFolder.newFolder("test-config").toPath();

        PromptTemplateEngine engine = new PromptTemplateEngine(baseDir);

        engine.saveCustomPrompt("simple-prompt", "Simple content", null);

        Path promptFile = baseDir.resolve("prompts").resolve("simple-prompt.json");
        assertThat(Files.exists(promptFile)).isTrue();

        String content = Files.readString(promptFile);
        assertThat(content).contains("simple-prompt");
        assertThat(content).contains("Simple content");
    }

    @Test
    public void anEngineWithoutABaseDirectoryIsRefusedWhenItIsMade() {
        // Without one there is nowhere to read the user's prompts from, and an engine that went on
        // without them would quietly ignore every prompt the user had edited.
        assertThatThrownBy(() -> new PromptTemplateEngine(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("baseDir");
    }

    @Test
    public void testParsePromptJson_ContentField() {
        PromptTemplateEngine engine = engine();

        String jsonContent = """
                             {
                                 "name": "test",
                                 "content": "This is the prompt content"
                             }
                             """;

        try {
            java.lang.reflect.Method method = PromptTemplateEngine.class.getDeclaredMethod(
                    "parseShippedPrompt", String.class);
            method.setAccessible(true);

            String result = (String) method.invoke(engine, jsonContent);

            assertThat(result).isEqualTo("This is the prompt content");
        } catch (Exception e) {
            fail("Failed to test JSON parsing: " + e.getMessage());
        }
    }

    @Test
    public void testParsePromptJson_TemplateField() {
        PromptTemplateEngine engine = engine();

        String jsonContent = """
                             {
                                 "name": "test",
                                 "template": "This is the template content"
                             }
                             """;

        try {
            java.lang.reflect.Method method = PromptTemplateEngine.class.getDeclaredMethod(
                    "parseShippedPrompt", String.class);
            method.setAccessible(true);

            String result = (String) method.invoke(engine, jsonContent);

            assertThat(result).isEqualTo("This is the template content");
        } catch (Exception e) {
            fail("Failed to test JSON parsing: " + e.getMessage());
        }
    }

    @Test
    public void testParsePromptJson_InvalidJson() {
        PromptTemplateEngine engine = engine();

        String invalidJson = "{ invalid json }";

        try {
            java.lang.reflect.Method method = PromptTemplateEngine.class.getDeclaredMethod(
                    "parseShippedPrompt", String.class);
            method.setAccessible(true);

            String result = (String) method.invoke(engine, invalidJson);

            // Should fallback to raw content
            assertThat(result).isEqualTo(invalidJson);
        } catch (Exception e) {
            fail("Failed to test JSON parsing: " + e.getMessage());
        }
    }
}
