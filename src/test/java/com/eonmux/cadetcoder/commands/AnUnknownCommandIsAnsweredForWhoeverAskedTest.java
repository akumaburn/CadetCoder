package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An unknown command is answered in terms of whoever asked for it.
 *
 * <h2>Why the model is not sent to /help</h2>
 *
 * <p>An unknown command told the model to run {@code /help} and that anything else "is sent to the
 * AI". Neither is true of a model's action, and the model spent its next turns running
 * {@code help} and {@code /help}. It is given the names it can use instead.</p>
 */
class AnUnknownCommandIsAnsweredForWhoeverAskedTest {

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    @Test
    void amodelAskingForAnUnknownCommandIsGivenTheNamesItCanUse() {
        CommandRegistry registry = TestServices.create().registry();

        int exit = ModelDispatch.run("frobnicate",
                () -> registry.executeRegistered("frobnicate", new String[] {"."}));

        assertThat(exit).isNotZero();
        assertThat(output.getAllOutput())
                .contains("Unknown command: frobnicate")
                .contains("read").contains("grep")
                .doesNotContain("sent to the AI")
                .doesNotContain("help' to list");
    }

    @Test
    void apersonAskingForAnUnknownCommandIsStillSentToHelp() {
        TestServices.create().registry().executeRegistered("frobnicate", new String[0]);

        assertThat(output.getAllOutput()).contains("help' to list every command");
    }
}
