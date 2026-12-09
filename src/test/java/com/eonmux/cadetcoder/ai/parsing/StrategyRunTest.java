package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.ai.parsing.ParsedResponse.ParsingStrategy;
import com.eonmux.cadetcoder.logging.DebugLogger;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class StrategyRunTest {

    private static final ParsingContext CONTEXT = new ParsingContext.Builder("do it").build();
    private static final double THRESHOLD = 0.7;

    @Test
    void anActionBlockWithActionsEndsTheSearchWhateverItsConfidence() {
        Stub block = Stub.reading("block", 0, ParsingStrategy.ACTION_BLOCK, 0.2);
        Stub json  = Stub.reading("json", 1, ParsingStrategy.JSON_SCHEMA, 0.9);

        StrategyRun.Pick pick = run(block, json).bestOf("reply", CONTEXT);

        assertThat(pick.strategy()).isSameAs(block);
        assertThat(json.calls).isEmpty();
    }

    @Test
    void theMostConfidentResultWins() {
        Stub weak   = Stub.reading("weak", 1, ParsingStrategy.JSON_SCHEMA, 0.4);
        Stub strong = Stub.reading("strong", 2, ParsingStrategy.TOOL_CALL, 0.6);

        assertThat(run(weak, strong).bestOf("reply", CONTEXT).strategy()).isSameAs(strong);
    }

    @Test
    void onATieTheHigherPriorityStrategyIsKept() {
        Stub first  = Stub.reading("first", 1, ParsingStrategy.JSON_SCHEMA, 0.5);
        Stub second = Stub.reading("second", 2, ParsingStrategy.TOOL_CALL, 0.5);

        assertThat(run(first, second).bestOf("reply", CONTEXT).strategy()).isSameAs(first);
    }

    @Test
    void aResultAtTheThresholdEndsTheSearch() {
        Stub sure  = Stub.reading("sure", 1, ParsingStrategy.JSON_SCHEMA, THRESHOLD);
        Stub later = Stub.reading("later", 2, ParsingStrategy.TOOL_CALL, 0.9);

        assertThat(run(sure, later).bestOf("reply", CONTEXT).strategy()).isSameAs(sure);
        assertThat(later.calls).isEmpty();
    }

    @Test
    void theFallbacksAreNotConsultedOnceAStructuredStrategyProducedActions() {
        Stub json     = Stub.reading("json", 1, ParsingStrategy.JSON_SCHEMA, 0.4);
        Stub semantic = Stub.reading("semantic", 4, ParsingStrategy.SEMANTIC_PARSING, 0.9);

        assertThat(run(json, semantic).bestOf("reply", CONTEXT).strategy()).isSameAs(json);
        assertThat(semantic.calls).isEmpty();
    }

    @Test
    void aStrategyThatFailsCostsOnlyItsOwnReading() {
        Stub broken = new Stub("broken", 1, true, reply -> { throw new IllegalStateException("bug"); });
        Stub json   = Stub.reading("json", 2, ParsingStrategy.JSON_SCHEMA, 0.5);

        StrategyRun.Pick pick = run(broken, json).bestOf("reply", CONTEXT);

        assertThat(pick.strategy()).isSameAs(json);
        assertThat(broken.calls).containsExactly("reply");
    }

    @Test
    void aStrategyThatFailsToJudgeTheReplyCostsOnlyItsOwnReading() {
        Stub json = Stub.reading("json", 2, ParsingStrategy.JSON_SCHEMA, 0.5);

        StrategyRun.Pick pick = new StrategyRun(List.of(new Misjudging(), json), THRESHOLD,
                                                DebugLogger.getInstance()).bestOf("reply", CONTEXT);

        assertThat(pick.strategy()).isSameAs(json);
    }

    @Test
    void aStrategyThatCannotHandleTheReplyIsNotAsked() {
        Stub unable = new Stub("unable", 1, false, reply -> result(ParsingStrategy.JSON_SCHEMA, 0.9));

        StrategyRun.Pick pick = run(unable).bestOf("reply", CONTEXT);

        assertThat(pick.result()).isNull();
        assertThat(pick.strategy()).isNull();
        assertThat(unable.calls).isEmpty();
    }

    @Test
    void anUnsuccessfulResultIsNeverPicked() {
        Stub failing = new Stub("failing", 1, true, reply -> new ParsedResponse.Builder(
            ParsedResponse.ParseResult.FORMAT_ERROR, ParsingStrategy.JSON_SCHEMA, reply).build());

        assertThat(run(failing).bestOf("reply", CONTEXT).result()).isNull();
    }

    @Test
    void onlyTheExplicitFormatsCountAsStructured() {
        assertThat(StrategyRun.isStructured(result(ParsingStrategy.XML_ACTION, 0.5))).isTrue();
        assertThat(StrategyRun.isStructured(result(ParsingStrategy.FUZZY_PARSING, 0.5))).isFalse();
        assertThat(StrategyRun.isStructured(null)).isFalse();
    }

    private static StrategyRun run(Stub... strategies) {
        return new StrategyRun(List.of(strategies), THRESHOLD, DebugLogger.getInstance());
    }

    private static ParsedResponse result(ParsingStrategy strategy, double confidence) {
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.SUCCESS, strategy, "reply")
            .addAction(new ParsedAction.Builder("ls").build())
            .setConfidence(confidence)
            .build();
    }

    /** A strategy with a defect in deciding whether it can read a reply. */
    private static final class Misjudging implements com.eonmux.cadetcoder.ai.parsing.ParsingStrategy {

        @Override
        public ParsedResponse parse(String response, ParsingContext context) {
            return result(ParsingStrategy.TOOL_CALL, 0.9);
        }

        @Override
        public boolean canHandle(String response) {
            throw new IllegalStateException("bug");
        }

        @Override public String getStrategyName() { return "misjudging"; }
        @Override public int getPriority() { return 1; }
        @Override public double getExpectedConfidence() { return 0.5; }
    }

    /** A strategy whose reading is given, and which records each reply it was asked to read. */
    private static final class Stub implements com.eonmux.cadetcoder.ai.parsing.ParsingStrategy {

        private final String name;
        private final int priority;
        private final boolean handles;
        private final Function<String, ParsedResponse> reading;
        private final List<String> calls = new ArrayList<>();

        Stub(String name, int priority, boolean handles, Function<String, ParsedResponse> reading) {
            this.name = name;
            this.priority = priority;
            this.handles = handles;
            this.reading = reading;
        }

        static Stub reading(String name, int priority, ParsingStrategy strategy, double confidence) {
            return new Stub(name, priority, true, reply -> result(strategy, confidence));
        }

        @Override
        public ParsedResponse parse(String response, ParsingContext context) {
            calls.add(response);
            return reading.apply(response);
        }

        @Override public String getStrategyName() { return name; }
        @Override public int getPriority() { return priority; }
        @Override public boolean canHandle(String response) { return handles; }
        @Override public double getExpectedConfidence() { return 0.5; }
    }
}
