package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.InterruptSignal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lines sent from the shell while a command runs wait in a queue, in the order sent.
 *
 * <h2>What is locked here</h2>
 *
 * <p>That the conversation the shell started takes the messages waiting at the front of the queue;
 * that it stops at the first line that has to wait for the command to end, so nothing is answered
 * out of order; that a conversation opened inside it, on another thread, or after a stop was asked
 * takes nothing; and that what is not taken is still there, in order, when the command ends.</p>
 */
class AmessageSentWhileACommandRunsWaitsItsTurnTest {

    private final QueuedMessages queued = new QueuedMessages(request -> { });

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        InterruptSignal.clear();
        output = new TestOutputCapture();
        output.startCapture();
        queued.ownedBy(Thread.currentThread());
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
        InterruptSignal.clear();
    }

    private static QueuedMessages.Line message(String text) {
        return new QueuedMessages.Line(text, text, text, text);
    }

    private static QueuedMessages.Line command(String text) {
        return new QueuedMessages.Line(text, text, text, null);
    }

    @Test
    void theConversationTakesTheMessagesAtTheFrontInOrder() {
        queued.add(message("also check the tests"));
        queued.add(message("and the docs"));

        try (QueuedMessages.Conversation conversation = queued.open()) {
            assertThat(conversation.take()).containsExactly("also check the tests", "and the docs");
            assertThat(conversation.take()).as("each is taken once").isEmpty();
        }
        assertThat(output.getAllOutput())
                .contains("Added to the conversation: also check the tests");
    }

    @Test
    void aLineThatMustWaitHoldsBackEverythingAfterIt() {
        queued.add(message("first"));
        queued.add(command("/ls"));
        queued.add(message("after the listing"));

        try (QueuedMessages.Conversation conversation = queued.open()) {
            assertThat(conversation.take()).containsExactly("first");
            conversation.delivered();
        }
        assertThat(queued.next().typed()).isEqualTo("/ls");
        assertThat(queued.next().typed()).isEqualTo("after the listing");
        assertThat(queued.next()).isNull();
    }

    @Test
    void aConversationOpenedInsideTheFirstTakesNothing() {
        queued.add(message("for the outer one"));

        try (QueuedMessages.Conversation outer = queued.open();
             QueuedMessages.Conversation inner = queued.open()) {
            assertThat(inner.take()).isEmpty();
            assertThat(outer.take()).containsExactly("for the outer one");
        }
    }

    @Test
    void aConversationOnAnotherThreadTakesNothing() throws Exception {
        queued.add(message("for the shell's command"));
        AtomicReference<List<String>> taken = new AtomicReference<>();

        Thread worker = new Thread(() -> {
            try (QueuedMessages.Conversation conversation = queued.open()) {
                taken.set(conversation.take());
            }
        });
        worker.start();
        worker.join();

        assertThat(taken.get()).isEmpty();
        assertThat(queued.size()).isEqualTo(1);
    }

    @Test
    void nothingIsTakenOnceAStopIsAsked() {
        queued.add(message("too late"));
        InterruptSignal.request();

        try (QueuedMessages.Conversation conversation = queued.open()) {
            assertThat(conversation.take()).isEmpty();
        }
        assertThat(queued.takeAll()).extracting(QueuedMessages.Line::typed)
                                            .containsExactly("too late");
    }

    @Test
    void aClosedConversationLetsTheNextOneTake() {
        queued.add(message("for the second run"));
        try (QueuedMessages.Conversation first = queued.open()) {
            assertThat(first).isNotSameAs(QueuedMessages.Conversation.NONE);
        }

        try (QueuedMessages.Conversation second = queued.open()) {
            assertThat(second.take()).containsExactly("for the second run");
        }
    }

    /**
     * A message the model never read stays part of the run it joined: its transcript, its resume
     * point and the session hold it. Run again on its own as well, it would reach the model twice.
     */
    @Test
    void aMessageTheModelNeverReadIsReportedAndNotRunAgain() {
        queued.add(message("also check the tests"));
        try (QueuedMessages.Conversation conversation = queued.open()) {
            assertThat(conversation.take()).containsExactly("also check the tests");
            queued.add(command("/ls"));
        }

        assertThat(queued.takeAll()).extracting(QueuedMessages.Line::typed)
                                            .containsExactly("/ls");
        assertThat(output.getAllOutput())
                .contains("The run ended before the model read: also check the tests");
    }

    @Test
    void aMessageTheModelReceivedIsNotSentAgain() {
        queued.add(message("also check the tests"));
        try (QueuedMessages.Conversation conversation = queued.open()) {
            conversation.take();
            conversation.delivered();
        }

        assertThat(queued.size()).isZero();
    }

    /**
     * The registry runs a command that can be interrupted on a thread of its own, so the shell's
     * command thread is never the one a chat or an agent run converses on.
     */
    @Test
    void aConversationTheRegistryRunsOnAThreadOfItsOwnStillTakes() {
        TestServices   services = TestServices.create();
        QueuedMessages shells   = services.services().queued();
        shells.ownedBy(Thread.currentThread());
        shells.add(message("for the chat"));
        AtomicReference<List<String>> taken = new AtomicReference<>();
        CommandRegistry registry = services.registry();
        registry.register("probe", new CommandRegistry.InterruptibleCommand() {
            @Override
            public void setInterruptionContext(
                    CommandRegistry.InterruptionContext context) {
            }

            @Override
            public int execute(String[] args) {
                try (QueuedMessages.Conversation conversation = shells.open()) {
                    taken.set(conversation.take());
                }
                return 0;
            }

            @Override
            public String getUsage() {
                return "probe";
            }
        });

        assertThat(registry.executeRegistered("probe", new String[0])).isZero();

        assertThat(taken.get()).containsExactly("for the chat");
    }
}
