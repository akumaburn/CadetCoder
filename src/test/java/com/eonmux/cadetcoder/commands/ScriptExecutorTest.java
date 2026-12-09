package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedConstruction;

import java.io.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Test class for ScriptExecutor
 */
public class ScriptExecutorTest {

    private final TestServices services = TestServices.create();

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private TestOutputCapture outputCapture;
    private File              scriptFile;

    @Before
    public void setUp() throws IOException {
        outputCapture = new TestOutputCapture();
        scriptFile    = tempFolder.newFile("test-script.cadet");
    }

    @After
    public void tearDown() {
        outputCapture.restore();
    }

    @Test
    public void testExecuteScript_EmptyFile() throws IOException {
        // Create empty script file
        try (FileWriter writer = new FileWriter(scriptFile)) {
            writer.write("");
        }

        ScriptExecutor executor = new ScriptExecutor(scriptFile.getPath(), services.commands());

        // Should execute without error
        assertThatCode(() -> executor.executeScript()).doesNotThrowAnyException();
    }

    @Test
    public void testExecuteScript_OnlyCommentsAndEmptyLines() throws IOException {
        try (FileWriter writer = new FileWriter(scriptFile)) {
            writer.write("# This is a comment\n");
            writer.write("\n");
            writer.write("  \n");
            writer.write("# Another comment\n");
            writer.write("\t\n");
        }

        ScriptExecutor executor = new ScriptExecutor(scriptFile.getPath(), services.commands());
        executor.executeScript();

        // Should not produce any output for comments and empty lines (except possibly logging)
        String output = outputCapture.getAllOutput();
        // Allow for logging or other framework output
        if (!output.isEmpty()) {
            assertThat(output).doesNotContain("Command")
                              .doesNotContain("failed")
                              .doesNotContain("Unknown");
        }
    }

    @Test
    public void testExecuteScript_ValidCommands() throws IOException {
        try (FileWriter writer = new FileWriter(scriptFile)) {
            writer.write("help\n");
            writer.write("read file.txt\n");
            writer.write("# Comment in between\n");
            writer.write("context add Main.java\n");
        }
        List<List<String>> ran = new ArrayList<>();

        try (MockedConstruction<CommandRegistry> mockRegistry = mockConstruction(CommandRegistry.class,
                (mock, context) -> {
                    when(mock.getCommand("help")).thenReturn(recording("help", ran));
                    when(mock.getCommand("read")).thenReturn(recording("read", ran));
                    when(mock.getCommand("context")).thenReturn(recording("context", ran));
                })) {

            ScriptExecutor executor = new ScriptExecutor(scriptFile.getPath(), services.commands());

            assertThat(executor.executeScript()).isZero();
            assertThat(ran).as("each command line runs once, in order, and the comment not at all")
                           .containsExactly(List.of("help"),
                                            List.of("read", "file.txt"),
                                            List.of("context", "add", "Main.java"));
        }
    }

    /** A command that notes each run, as its name followed by its arguments, and succeeds. */
    private static CommandRegistry.Command recording(String name, List<List<String>> ran) {
        return new CommandRegistry.Command() {
            @Override
            public int execute(String[] args) {
                List<String> run = new ArrayList<>();
                run.add(name);
                run.addAll(Arrays.asList(args));
                ran.add(run);
                return 0;
            }

            @Override
            public String getUsage() {
                return name;
            }
        };
    }

    @Test
    public void testExecuteScript_CommandFailure() throws IOException {
        try (FileWriter writer = new FileWriter(scriptFile)) {
            writer.write("failing-command arg1 arg2\n");
        }

        try (MockedConstruction<CommandRegistry> mockRegistry = mockConstruction(CommandRegistry.class,
                (mock, context) -> {
                    CommandRegistry.Command failingCommand = mock(CommandRegistry.Command.class);
                    when(failingCommand.execute(new String[] {"arg1", "arg2"})).thenReturn(1);
                    when(mock.getCommand("failing-command")).thenReturn(failingCommand);
                })) {

            ScriptExecutor executor = new ScriptExecutor(scriptFile.getPath(), services.commands());
            executor.executeScript();

            String output = outputCapture.getAllOutput();
            assertThat(output).contains("Command 'failing-command' failed with exit code 1");
        }
    }

    @Test
    public void testExecuteScript_UnknownCommand() throws IOException {
        try (FileWriter writer = new FileWriter(scriptFile)) {
            writer.write("unknown-command arg1\n");
        }

        try (MockedConstruction<CommandRegistry> mockRegistry = mockConstruction(CommandRegistry.class,
                (mock, context) -> {
                    when(mock.getCommand("unknown-command")).thenReturn(null);
                })) {

            ScriptExecutor executor = new ScriptExecutor(scriptFile.getPath(), services.commands());
            executor.executeScript();

            String output = outputCapture.getAllOutput();
            assertThat(output).contains("Unknown command in script: unknown-command");
        }
    }

    @Test
    public void testExecuteScript_FileNotFound() {
        ScriptExecutor executor = new ScriptExecutor("/nonexistent/script.cadet", services.commands());

        assertThatThrownBy(() -> executor.executeScript())
                .isInstanceOf(IOException.class);

        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Failed to execute script");
    }

    @Test
    public void testExecuteScript_CommandThrowsException() throws IOException {
        try (FileWriter writer = new FileWriter(scriptFile)) {
            writer.write("error-command\n");
        }

        try (MockedConstruction<CommandRegistry> mockRegistry = mockConstruction(CommandRegistry.class,
                (mock, context) -> {
                    CommandRegistry.Command errorCommand = mock(CommandRegistry.Command.class);
                    when(errorCommand.execute(any())).thenThrow(new RuntimeException("Command error"));
                    when(mock.getCommand("error-command")).thenReturn(errorCommand);
                })) {

            ScriptExecutor executor = new ScriptExecutor(scriptFile.getPath(), services.commands());

            // Not swallowed into a false success: the failure ends the script and reaches the
            // registry that dispatched it, which reports it once.
            assertThatThrownBy(() -> executor.executeScript())
                    .isInstanceOf(RuntimeException.class)
                    .hasMessage("Command error");
        }
    }

    @Test
    public void testExecuteScript_ComplexScript() throws IOException {
        try (FileWriter writer = new FileWriter(scriptFile)) {
            writer.write("# CadetCoder Script Example\n");
            writer.write("# Initialize project context\n");
            writer.write("\n");
            writer.write("context add src/Main.java\n");
            writer.write("context add src/Utils.java\n");
            writer.write("\n");
            writer.write("# Read configuration\n");
            writer.write("read config.json\n");
            writer.write("\n");
            writer.write("# Run analysis\n");
            writer.write("analyze\n");
            writer.write("suggest improvements\n");
            writer.write("\n");
            writer.write("# This command will fail\n");
            writer.write("unknown-cmd\n");
            writer.write("\n");
            writer.write("# Continue with other commands\n");
            writer.write("help\n");
        }

        try (MockedConstruction<CommandRegistry> mockRegistry = mockConstruction(CommandRegistry.class,
                (mock, context) -> {
                    // Mock successful commands
                    CommandRegistry.Command contextCommand = mock(CommandRegistry.Command.class);
                    when(contextCommand.execute(any())).thenReturn(0);
                    when(mock.getCommand("context")).thenReturn(contextCommand);

                    CommandRegistry.Command readCommand = mock(CommandRegistry.Command.class);
                    when(readCommand.execute(any())).thenReturn(0);
                    when(mock.getCommand("read")).thenReturn(readCommand);

                    CommandRegistry.Command analyzeCommand = mock(CommandRegistry.Command.class);
                    when(analyzeCommand.execute(any())).thenReturn(0);
                    when(mock.getCommand("analyze")).thenReturn(analyzeCommand);

                    CommandRegistry.Command suggestCommand = mock(CommandRegistry.Command.class);
                    when(suggestCommand.execute(any())).thenReturn(0);
                    when(mock.getCommand("suggest")).thenReturn(suggestCommand);

                    CommandRegistry.Command helpCommand = mock(CommandRegistry.Command.class);
                    when(helpCommand.execute(any())).thenReturn(0);
                    when(mock.getCommand("help")).thenReturn(helpCommand);

                    // Unknown command returns null
                    when(mock.getCommand("unknown-cmd")).thenReturn(null);
                })) {

            ScriptExecutor executor = new ScriptExecutor(scriptFile.getPath(), services.commands());
            executor.executeScript();

            // Verify all commands were attempted
            CommandRegistry registry = mockRegistry.constructed().get(0);
            verify(registry, times(2)).getCommand("context");
            verify(registry).getCommand("read");
            verify(registry).getCommand("analyze");
            verify(registry).getCommand("suggest");
            verify(registry).getCommand("unknown-cmd");
            verify(registry).getCommand("help");

            // Check output contains error for unknown command
            String output = outputCapture.getAllOutput();
            assertThat(output).contains("Unknown command in script: unknown-cmd");
        }
    }

    @Test
    public void testExecuteScript_CommandWithMultipleSpaces() throws IOException {
        try (FileWriter writer = new FileWriter(scriptFile)) {
            writer.write("command   arg1    arg2     arg3\n");
        }
        List<List<String>> ran = new ArrayList<>();

        try (MockedConstruction<CommandRegistry> mockRegistry = mockConstruction(CommandRegistry.class,
                (mock, context) -> when(mock.getCommand("command")).thenReturn(recording("command", ran)))) {

            ScriptExecutor executor = new ScriptExecutor(scriptFile.getPath(), services.commands());

            assertThat(executor.executeScript()).isZero();
            assertThat(ran).as("a run of spaces separates two arguments, and makes no empty one")
                           .containsExactly(List.of("command", "arg1", "arg2", "arg3"));
        }
    }
}