package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.commands.CommandRegistry;
import com.eonmux.cadetcoder.commands.HelpCommand;
import com.eonmux.cadetcoder.commands.PlanModeCommand;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

public class CommandFactoryTest {

    private static final String COMMAND_PACKAGE = "com.eonmux.cadetcoder.commands";

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void anAnnotatedNameIsTheNameACommandIsRegisteredUnder() {
        CommandRegistry registry = TestServices.create().registry();

        assertThat(registry.getCommands()).containsKeys("plan", "ubermode", "help", "read");
        assertThat(registry.getCommands()).doesNotContainKeys("planmode", "ubermodecommand");
    }

    /**
     * A command class the factory does not construct is never registered, so nothing can run it.
     * The factory is the one list of commands; this is what keeps it from missing one.
     */
    @Test
    public void everyCommandClassIsRegistered() throws IOException, URISyntaxException {
        Set<Class<?>> registered = TestServices.create().registry().getCommands().values().stream()
                                               .map(Object::getClass)
                                               .collect(Collectors.toSet());

        assertThat(registered).containsExactlyInAnyOrderElementsOf(commandClasses());
    }

    @Test
    public void aCommandThatAsksForTheRegistryIsGivenTheOneItIsIn() throws ReflectiveOperationException {
        CommandRegistry registry = TestServices.create().registry();
        HelpCommand     help     = (HelpCommand) registry.getCommand("help");

        Field given = HelpCommand.class.getDeclaredField("registry");
        given.setAccessible(true);
        assertThat(given.get(help)).isSameAs(registry);
    }

    @Test
    public void anotherRegistryGetsInstancesOfItsOwn() {
        TestServices    services = TestServices.create();
        CommandRegistry first    = services.registry();
        CommandRegistry second   = services.registry();

        assertThat(second.getCommands().keySet()).isEqualTo(first.getCommands().keySet());
        assertThat(second.getCommand("read")).isNotSameAs(first.getCommand("read"));
    }

    /** A plan is made over several invocations, and each registry has a plan command of its own. */
    @Test
    public void everyRegistryOfARunWorksOnThePlanOfThatRun() throws ReflectiveOperationException {
        TestServices services = TestServices.create();

        assertThat(planOf(services.registry())).isSameAs(services.services().plans())
                                               .isSameAs(planOf(services.registry()));
        assertThat(planOf(TestServices.create().registry())).isNotSameAs(services.services().plans());
    }

    private static Object planOf(CommandRegistry registry) throws ReflectiveOperationException {
        Field draft = PlanModeCommand.class.getDeclaredField("draft");
        draft.setAccessible(true);
        return draft.get(registry.getCommand("plan"));
    }

    /** The concrete command classes of the command package, read from where its classes are. */
    private static Set<Class<?>> commandClasses() throws IOException, URISyntaxException {
        Path classes = Path.of(CommandRegistry.class.getProtectionDomain().getCodeSource()
                                                    .getLocation().toURI())
                           .resolve(COMMAND_PACKAGE.replace('.', '/'));
        try (Stream<Path> files = Files.list(classes)) {
            return files.map(file -> file.getFileName().toString())
                        .filter(name -> name.endsWith(".class") && !name.contains("$"))
                        .map(name -> load(name.substring(0, name.length() - ".class".length())))
                        .filter(CommandFactoryTest::isConcreteCommand)
                        .collect(Collectors.toSet());
        }
    }

    private static boolean isConcreteCommand(Class<?> type) {
        return CommandRegistry.Command.class.isAssignableFrom(type) && !type.isInterface()
               && !Modifier.isAbstract(type.getModifiers());
    }

    private static Class<?> load(String simpleName) {
        try {
            return Class.forName(COMMAND_PACKAGE + "." + simpleName);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("A compiled class cannot be loaded: " + simpleName, e);
        }
    }
}
