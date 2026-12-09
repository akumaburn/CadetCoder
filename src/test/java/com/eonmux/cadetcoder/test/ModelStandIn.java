package com.eonmux.cadetcoder.test;

import com.eonmux.cadetcoder.ai.AIClient;
import com.eonmux.cadetcoder.ai.ModelChoice;
import com.eonmux.cadetcoder.ai.request.PromptData;

import java.util.Map;
import java.util.Objects;

/**
 * Who answers a run's requests, changed by the test as it goes on.
 *
 * <p>For a test whose run is put to one stub and then carried on by another over the same
 * services -- interrupted by the first, resumed with the second. The services keep the client they
 * chose, so the stand-in hands them one client that asks whichever stub was named last.</p>
 *
 * <p>Thread-safe: the stub is swapped on the test's thread and read on the run's.</p>
 */
public final class ModelStandIn implements ModelChoice {

    private volatile StubbedProvider answering;

    private final AIClient client = new AIClient() {
        @Override
        public String complete(PromptData promptData, Map<String, Object> parameters) {
            return answering.choose().complete(promptData, parameters);
        }

        @Override
        public boolean isAvailable() {
            return answering.choose().isAvailable();
        }

        @Override
        public String getModelName() {
            return answering.choose().getModelName();
        }
    };

    /** @param first who answers until the test names another */
    public ModelStandIn(StubbedProvider first) {
        this.answering = Objects.requireNonNull(first, "first");
    }

    /**
     * Has {@code next} answer every request from now on.
     *
     * @param next the stub that answers
     * @return {@code next}, for the test to read what it was asked
     */
    public StubbedProvider answerWith(StubbedProvider next) {
        answering = Objects.requireNonNull(next, "next");
        return next;
    }

    @Override
    public AIClient choose() {
        return client;
    }

    @Override
    public AIClient forModel(String model) {
        return client;
    }
}
