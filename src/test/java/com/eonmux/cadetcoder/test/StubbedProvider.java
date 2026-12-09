package com.eonmux.cadetcoder.test;

import com.eonmux.cadetcoder.ai.AIClient;
import com.eonmux.cadetcoder.ai.ModelChoice;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.net.ProviderExchange;
import com.eonmux.cadetcoder.util.InterruptSignal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A provider that answers with what the test says, and remembers what it was asked.
 *
 * <p>Stood in for the provider the settings name by building the services over it, as
 * {@code TestServices.answeredBy(stub)} does, so every request the services put to a model reaches
 * it -- whichever model the request names, since a stub answers for all of them. Nothing is
 * installed anywhere: the stub ends with the services built over it.</p>
 *
 * <p>Thread-safe: a run may ask from a worker thread while the test reads what was asked.</p>
 */
public final class StubbedProvider implements ModelChoice {

    private final Recorder recorder;

    private StubbedProvider(Recorder recorder) {
        if (recorder.replies.isEmpty() && recorder.failure == null && recorder.script == null) {
            throw new IllegalArgumentException("a stubbed provider needs something to answer with");
        }
        this.recorder = recorder;
    }

    /**
     * A provider that gives these replies in order, repeating the last one for as long as it is
     * asked.
     *
     * @param replies what the model says, in order; at least one
     * @return the stub
     */
    public static StubbedProvider answering(String... replies) {
        return new StubbedProvider(new Recorder(Script.of(replies)));
    }

    /**
     * A provider that gives these replies in order until the user interrupts, at request number
     * {@code stoppedAt}.
     *
     * <p>That request behaves as a request cut off by F2 does: the interrupt is asked for, and the
     * request fails as stopped before the model answered.</p>
     *
     * @param stoppedAt which request is interrupted, counting from 1
     * @param replies   what the model says before then, in order; at least one
     * @return the stub
     */
    public static StubbedProvider interruptedAt(int stoppedAt, String... replies) {
        return new StubbedProvider(new Recorder(Script.of(replies).stoppedAt(stoppedAt)));
    }

    /**
     * A provider that gives these replies in order until request number {@code failedAt}, which
     * the provider refuses.
     *
     * <p>The refusal is one that no retry can change, a revoked key, so no wait or question stands
     * between the failure and the end of the run.</p>
     *
     * @param failedAt which request fails, counting from 1
     * @param replies  what the model says before then, in order; at least one
     * @return the stub
     */
    public static StubbedProvider refusingAt(int failedAt, String... replies) {
        return new StubbedProvider(new Recorder(Script.of(replies).refusedAt(failedAt)));
    }

    /**
     * A provider whose every call fails, the way an unreachable one does.
     *
     * @param why what the failure says
     * @return the stub
     */
    public static StubbedProvider failing(String why) {
        return failingWith(new IllegalStateException(why));
    }

    /**
     * A provider whose every call fails with this exact failure.
     *
     * <p>For the cases where WHICH failure it is decides what happens: a run tells a provider that
     * refused the request apart from one that was never reached, and only the real exception types
     * carry that.</p>
     *
     * @param failure what every request throws
     * @return the stub
     */
    public static StubbedProvider failingWith(RuntimeException failure) {
        return new StubbedProvider(new Recorder(Script.of().failingWith(failure)));
    }

    /**
     * A provider that answers each request as {@code answer} says.
     *
     * <p>For the cases where the answer depends on what was sent: the function may report usage the
     * way a backend does, or throw the failure a provider gives for that prompt.</p>
     *
     * @param answer what the model says to a request; it may throw
     * @return the stub
     */
    public static StubbedProvider answeringWith(Function<PromptData, String> answer) {
        return new StubbedProvider(new Recorder(Script.of().answeringWith(answer)));
    }

    @Override
    public AIClient choose() {
        return recorder;
    }

    @Override
    public AIClient forModel(String model) {
        return recorder;
    }

    /** @return every request made to this stub, in order */
    public List<PromptData> asked() {
        synchronized (recorder) {
            return List.copyOf(recorder.asked);
        }
    }

    /** @return the most recent request, or {@code null} if the stub was never asked anything */
    public PromptData lastAsked() {
        List<PromptData> asked = asked();
        return asked.isEmpty() ? null : asked.get(asked.size() - 1);
    }

    /** @return the user prompt of the most recent request, or {@code ""} if there was none */
    public String lastUserPrompt() {
        PromptData last = lastAsked();
        return last == null ? "" : last.getUserPrompt();
    }

    /**
     * What the stub answers with.
     *
     * @param replies   the replies, in order, the last repeated
     * @param stoppedAt the request the user interrupts, counting from 1, or 0 for none
     * @param refusedAt the request the provider refuses, counting from 1, or 0 for none
     * @param failure   what every request throws, or {@code null}
     * @param script    what answers each request in place of the replies, or {@code null}
     */
    private record Script(List<String> replies, int stoppedAt, int refusedAt,
                          RuntimeException failure, Function<PromptData, String> script) {

        static Script of(String... replies) {
            return new Script(replies == null ? List.of() : Arrays.asList(replies), 0, 0, null,
                              null);
        }

        Script stoppedAt(int request) {
            return new Script(replies, request, refusedAt, failure, script);
        }

        Script refusedAt(int request) {
            return new Script(replies, stoppedAt, request, failure, script);
        }

        Script failingWith(RuntimeException thrown) {
            return new Script(replies, stoppedAt, refusedAt, thrown, script);
        }

        Script answeringWith(Function<PromptData, String> answer) {
            return new Script(replies, stoppedAt, refusedAt, failure, answer);
        }
    }

    /** The client itself: answers from the script, keeps what it was given. */
    private static final class Recorder implements AIClient {

        private static final String MODEL = "test/stub";

        private final List<String>                 replies;
        private final int                          stoppedAt;
        private final int                          refusedAt;
        private final RuntimeException             failure;
        private final Function<PromptData, String> script;
        private final List<PromptData>             asked = new ArrayList<>();

        private Recorder(Script given) {
            this.replies   = given.replies();
            this.stoppedAt = given.stoppedAt();
            this.refusedAt = given.refusedAt();
            this.failure   = given.failure();
            this.script    = given.script();
        }

        @Override
        public String complete(PromptData promptData, Map<String, Object> parameters) {
            int number;
            synchronized (this) {
                asked.add(promptData);
                number = asked.size();
            }
            if (number == stoppedAt) {
                InterruptSignal.request();
                throw LLMException.stopped(null, MODEL, null, null);
            }
            if (number == refusedAt) {
                throw new LLMException(LLMException.Kind.AUTH, "The provider refused the key.",
                                       ProviderExchange.to(null, MODEL, null).answered(401, null),
                                       null);
            }
            if (failure != null) {
                throw failure;
            }
            if (script != null) {
                return script.apply(promptData);
            }
            return replies.get(Math.min(number - 1, replies.size() - 1));
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public String getModelName() {
            return MODEL;
        }
    }
}
