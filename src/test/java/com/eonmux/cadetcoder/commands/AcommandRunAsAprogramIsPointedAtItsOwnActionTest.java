package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A CadetCoder command given to {@code bash} is pointed at the action it should have been.
 *
 * <p>A model ran {@code bash job list}. The shell answered "job: command not found", and the model
 * spent its next request on working out that {@code job} is one of this tool's commands.</p>
 */
class AcommandRunAsAprogramIsPointedAtItsOwnActionTest {

    private TestOutputCapture output;

    @BeforeEach
    void setUp() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
        System.clearProperty(CommandApproval.PROPERTY);
    }

    @Test
    void themodelIsToldToRunItAsItsOwnAction() {
        // The registered instance, over services whose safety check lets the line run.
        StubbedProvider         model = StubbedProvider.answering("ALLOW: it only lists jobs.");
        CommandRegistry.Command bash  =
                TestServices.answeredBy(model).registry().getCommand("bash");

        int exit = ModelDispatch.run("bash", () -> bash.execute(new String[] {"job list"}));

        assertThat(exit).as(output.getAllOutput()).isEqualTo(127);
        assertThat(output.getAllOutput()).contains("'job' is a CadetCoder command").contains("COMMAND: job");
    }
}
