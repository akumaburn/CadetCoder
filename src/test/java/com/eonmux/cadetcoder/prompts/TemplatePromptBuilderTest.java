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
import static org.assertj.core.api.Assertions.fail;

/**
 * Test class for TemplatePromptBuilder
 */
public class TemplatePromptBuilderTest {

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
    public void testTemplatePromptBuilder_Constructor() {
        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine(), "test-prompt");

        assertThat(builder).isNotNull();
    }

    @Test
    public void testWith_SingleVariable() {
        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine(), "test-prompt");
        TemplatePromptBuilder result  = builder.with("name", "Alice");

        assertThat(result).isSameAs(builder); // Fluent interface
    }

    @Test
    public void testWith_NullValues() {
        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine(), "test-prompt");

        // Should not throw exception with null values
        TemplatePromptBuilder result1 = builder.with(null, "value");
        TemplatePromptBuilder result2 = builder.with("name", null);
        TemplatePromptBuilder result3 = builder.with(null, null);

        assertThat(result1).isSameAs(builder);
        assertThat(result2).isSameAs(builder);
        assertThat(result3).isSameAs(builder);
    }

    @Test
    public void testWithAll_MultipleVariables() {
        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine(), "test-prompt");

        Map<String, String> variables = new HashMap<>();
        variables.put("name", "Alice");
        variables.put("age", "30");
        variables.put("city", "New York");

        TemplatePromptBuilder result = builder.withAll(variables);

        assertThat(result).isSameAs(builder); // Fluent interface
    }

    @Test
    public void testWithAll_NullMap() {
        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine(), "test-prompt");

        // Should not throw exception with null map
        TemplatePromptBuilder result = builder.withAll(null);

        assertThat(result).isSameAs(builder);
    }

    @Test
    public void testBuild() {
        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine(), "test-prompt");
        builder.with("name", "Alice")
               .with("greeting", "Hello");

        String result = builder.build();

        assertThat(result).isNotNull();
        assertThat(result).contains("test-prompt");
    }

    @Test
    public void testGetRawTemplate() {
        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine(), "test-prompt");

        String rawTemplate = builder.getRawTemplate();

        assertThat(rawTemplate).isNotNull();
        assertThat(rawTemplate).contains("test-prompt");
    }

    @Test
    public void testFluentInterface_ChainedCalls() {
        Map<String, String> baseVars = new HashMap<>();
        baseVars.put("base1", "value1");
        baseVars.put("base2", "value2");

        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine(), "test-prompt");
        String result = builder
                .withAll(baseVars)
                .with("extra", "value")
                .with("final", "last")
                .build();

        assertThat(result).isNotNull();
        assertThat(result).contains("test-prompt");
    }

    @Test
    public void testStaticFactory_Chat() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.chat(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testStaticFactory_Edit() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.edit(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testStaticFactory_Analyze() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.analyze(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testStaticFactory_Explain() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.explain(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testStaticFactory_Suggest() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.suggest(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testStaticFactory_Refactor() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.refactor(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testStaticFactory_Agent() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.agent(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testStaticFactory_WebFetch() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.webFetch(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testStaticFactory_WebSearch() {
        TemplatePromptBuilder builder = TemplatePromptBuilder.webSearch(engine());

        assertThat(builder).isNotNull();

        String result = builder.build();
        assertThat(result).isNotNull();
        assertThat(result).isNotEmpty();
    }

    @Test
    public void testComplexScenario_WithVariableSubstitution() throws IOException {
        Path baseDir = tempFolder.newFolder("test-config").toPath();

        // Create user prompt directory and file with variables
        Path promptsDir = baseDir.resolve("prompts");
        Files.createDirectories(promptsDir);

        String userPromptContent = """
                                   {
                                       "name": "custom-greeting",
                                       "version": "1.0", 
                                       "content": "Hello {{name}}, welcome to {{location}}! Your role is {{role}}."
                                   }
                                   """;

        Files.writeString(promptsDir.resolve("custom-greeting.json"), userPromptContent);

        // Test the builder with this custom prompt
        PromptTemplateEngine  engine  = new PromptTemplateEngine(baseDir);
        TemplatePromptBuilder builder = new TemplatePromptBuilder(engine, "custom-greeting");
        String result = builder
                .with("name", "Alice")
                .with("location", "CadetCoder")
                .with("role", "developer")
                .build();

        assertThat(result).isEqualTo("Hello Alice, welcome to CadetCoder! Your role is developer.");
    }
}
