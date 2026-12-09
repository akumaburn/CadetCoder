package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.ai.parsing.ParsedAction;
import com.eonmux.cadetcoder.ai.parsing.ParsingContext;
import com.eonmux.cadetcoder.ai.parsing.SecurityValidator;
import com.eonmux.cadetcoder.commands.CommandRegistry;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.harness.Json;
import com.eonmux.cadetcoder.harness.cadet.CommandEnvironment;
import com.eonmux.cadetcoder.harness.env.StepOutcome;
import com.eonmux.cadetcoder.harness.run.RunRequest;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code security.allowedActions} covers.
 *
 * <h2>The defect</h2>
 *
 * <p>The setting names the only commands an agent may run. It was read in one place,
 * {@code SecurityValidator.validateAction}, which screens the classic {@code chat} loop. The default
 * {@code agent} harness never consults that validator: it reads an action, builds a
 * {@code CommandInvocation}, and runs it. So a user who narrowed the list to {@code read} and
 * {@code search} narrowed nothing at all on the path the tool runs by default, and {@code bash} went
 * through untouched.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>That the rule lives in one class and both paths ask it the same question, so the answer cannot
 * differ between them. An empty list still means "no list", which is the shipped default and permits
 * everything.</p>
 */
public class AnarrowedActionListNarrowsBothAgentsTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** Services whose {@code security.allowedActions} is {@code allowed}. */
    private static TestServices withAllowed(String... allowed) {
        TestServices services = TestServices.create();
        services.settings().getSecurity().setAllowedActions(allowed);
        return services;
    }

    /** The security settings of services whose {@code security.allowedActions} is {@code allowed}. */
    private static SecurityConfig allowing(String... allowed) {
        SecurityConfig security = new Configuration().getSecurity();
        security.setAllowedActions(allowed);
        return security;
    }

    @Test
    public void anEmptyListPermitsEverything() {
        SecurityConfig security = allowing();

        assertThat(AllowedActions.permits(security, "bash")).isTrue();
        assertThat(AllowedActions.permits(security, "write")).isTrue();
        assertThat(AllowedActions.reasonToRefuse(security, "bash")).isNull();
    }

    @Test
    public void anAbsentListMeansNoList() {
        // A configuration that holds null, rather than an empty array, must not refuse everything.
        // The shipped default permits everything, so that is what an absent list means here too.
        SecurityConfig security = new Configuration().getSecurity();
        security.setAllowedActions(null);

        assertThat(AllowedActions.permits(security, "bash")).isTrue();
    }

    @Test
    public void anarrowedListPermitsOnlyWhatItNames() {
        SecurityConfig security = allowing("read", "search");

        assertThat(AllowedActions.permits(security, "read")).isTrue();
        assertThat(AllowedActions.permits(security, "search")).isTrue();
        assertThat(AllowedActions.permits(security, "bash")).isFalse();
        assertThat(AllowedActions.permits(security, "write")).isFalse();
    }

    @Test
    public void theNameIsMatchedWithoutRegardToCaseOrSurroundingSpace() {
        SecurityConfig security = allowing("Read");

        assertThat(AllowedActions.permits(security, "read")).isTrue();
        assertThat(AllowedActions.permits(security, "  READ  ")).isTrue();
    }

    @Test
    public void arefusalNamesTheActionAndTheSetting() {
        assertThat(AllowedActions.reasonToRefuse(allowing("read"), "bash"))
                .contains("bash")
                .contains("security.allowedActions");
    }

    @Test
    public void anActionNamingNothingIsRefusedRatherThanPermitted() {
        SecurityConfig security = allowing("read");

        assertThat(AllowedActions.permits(security, null)).isFalse();
        assertThat(AllowedActions.permits(security, "")).isFalse();
    }

    @Test
    public void theClassicLoopAsksTheSameRule() {
        // SecurityValidator keeps its refusal, and it now comes from the shared rule rather than
        // from a second copy of the list-matching code.
        TestServices services = withAllowed("read");
        ParsedAction action = new ParsedAction.Builder("bash")
                .addParameter("command", "ls -la")
                .setReasoning("Look around")
                .build();
        SecurityValidator.ValidationResult verdict =
                new SecurityValidator(services.services().safeguards()).validateAction(
                        action,
                        new ParsingContext.Builder("do some work")
                                .workingDirectory(System.getProperty("user.dir"))
                                .build());

        assertThat(verdict.isValid()).isFalse();
        assertThat(verdict.getViolations())
                .anySatisfy(entry -> assertThat(entry).contains("security.allowedActions"));
    }

    @Test
    public void theAgentHarnessRefusesWhatTheListLeavesOut() throws Exception {
        AtomicInteger   ran      = new AtomicInteger();
        TestServices    services = withAllowed("read");
        CommandRegistry commands = services.registry();
        commands.register("bash", counting(ran));

        StepOutcome happened = world(commands, services).act(action("bash rm -rf src"));

        assertThat(ran).as("the command must not run at all").hasValue(0);
        assertThat(Json.at(happened.observation(), "exit")).isEqualTo(1);
        assertThat((String) Json.at(happened.observation(), "output"))
                .contains("security.allowedActions");
        assertThat(happened.isTerminal())
                .as("a refusal costs a step; it does not end the run")
                .isFalse();
    }

    @Test
    public void theAgentHarnessStillRunsWhatTheListNames() throws Exception {
        AtomicInteger   ran      = new AtomicInteger();
        TestServices    services = withAllowed("read");
        CommandRegistry commands = services.registry();
        commands.register("read", counting(ran));

        world(commands, services).act(action("read pom.xml"));

        assertThat(ran).hasValue(1);
    }

    @Test
    public void theAgentHarnessIsUnchangedWhenNoListIsSet() throws Exception {
        AtomicInteger   ran      = new AtomicInteger();
        TestServices    services = withAllowed();
        CommandRegistry commands = services.registry();
        commands.register("bash", counting(ran));

        world(commands, services).act(action("bash ls"));

        assertThat(ran).hasValue(1);
    }

    /** An environment over an empty workspace, held to the services' rules. */
    private CommandEnvironment world(CommandRegistry commands, TestServices services) {
        return new CommandEnvironment(commands, RunRequest.of("do some work", folder.getRoot().toPath()),
                                      services.actionRules());
    }

    /** An action in the shape the model writes. */
    private static Map<String, Object> action(String line) {
        Map<String, Object> asked = new LinkedHashMap<>();
        asked.put("command", line);
        return asked;
    }

    /** A command that records having run and succeeds. */
    private static CommandRegistry.Command counting(AtomicInteger ran) {
        return new CommandRegistry.Command() {
            @Override
            public int execute(String[] args) {
                ran.incrementAndGet();
                return 0;
            }

            @Override
            public String getUsage() {
                return "counting";
            }
        };
    }
}
