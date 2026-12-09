package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A recovery strategy that breaks on a reply costs only its own attempt; the next one is tried. */
class OneRecoveryStrategyFailingLeavesTheOthersTest {

    private static final ParsingContext CONTEXT = new ParsingContext.Builder("look around").build();

    @Test
    void aStrategyThatBreaksIsSkippedAndTheNextOneRecovers() {
        ReplyRecovery recovery = new ReplyRecovery(List.of(
                strategy("Broken", () -> {
                    throw new IllegalStateException("the reply has no end");
                }),
                strategy("Working", () -> ReplyRecovery.RecoveryResult.success("{}", "Working"))));

        ReplyRecovery.RecoveryResult result = recovery.attemptRecovery("reply", CONTEXT, "json error");

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getStrategy()).isEqualTo("Working");
    }

    @Test
    void whenEveryStrategyBreaksNothingIsRecovered() {
        ReplyRecovery recovery = new ReplyRecovery(List.of(strategy("Broken", () -> {
            throw new IllegalStateException("the reply has no end");
        })));

        assertThat(recovery.attemptRecovery("reply", CONTEXT, "json error").isSuccess()).isFalse();
    }

    private interface Attempt {
        ReplyRecovery.RecoveryResult get();
    }

    private static ReplyRecovery.RecoveryStrategy strategy(String name, Attempt attempt) {
        return new ReplyRecovery.RecoveryStrategy() {
            @Override
            public ReplyRecovery.RecoveryResult recover(String response, ParsingContext context,
                                                        String error) {
                return attempt.get();
            }

            @Override
            public String getStrategyName() {
                return name;
            }
        };
    }
}
