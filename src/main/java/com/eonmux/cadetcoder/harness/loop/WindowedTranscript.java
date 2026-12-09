package com.eonmux.cadetcoder.harness.loop;

import java.util.function.Supplier;

/**
 * Everything a run has said, kept inside the model's context window.
 *
 * <p>Not safe for use by more than one thread: one run asks, hears and compacts in turn.</p>
 */
final class WindowedTranscript {

    /** How a turn from the driver is marked, so nothing it says reads as a tool or as the agent. */
    static final String SPEAKING = "[harness] ";

    /** What separates the parts of one turn. */
    static final String BREAK = System.lineSeparator() + System.lineSeparator();

    /** How the statement of where the run stands opens, when a compaction makes one. */
    private static final String COMPACTED = SPEAKING + "the transcript was compacted";

    /** What is left of an earlier such statement once a later one replaces it. */
    private static final String SUPERSEDED =
            SPEAKING + "the transcript was compacted here; a later statement of where the run "
            + "stands replaces the one that was here.";

    private final String           system;
    private final HarnessLimits    limits;
    private final RunWatch         watch;
    private final Supplier<String> standing;

    private Transcript transcript = Transcript.empty();

    /** What the latest request carried, in tokens as its reasoner counted and in characters. */
    private long tokensSent;
    private long charactersSent;

    /**
     * @param system   the instructions every request carries
     * @param limits   when to compact and how many answers to keep
     * @param watch    who is told when the transcript is compacted
     * @param standing where the run stands, as a compaction says it instead of what it gave up
     */
    WindowedTranscript(String system, HarnessLimits limits, RunWatch watch, Supplier<String> standing) {
        this.system   = system;
        this.limits   = limits;
        this.watch    = watch;
        this.standing = standing;
    }

    /** Everything said so far. */
    Transcript transcript() {
        return transcript;
    }

    /** Says one more thing. */
    void add(Turn turn) {
        transcript = transcript.plus(turn);
    }

    /**
     * Puts the instructions and the transcript to a reasoner.
     *
     * @return its reply
     * @throws PromptTooLong when the request is longer than the model's context window
     */
    Reply ask(Reasoner reasoner) {
        charactersSent = charactersNow();
        return reasoner.think(system, transcript);
    }

    /** Takes the size of the request a reply answered, as its reasoner counted it. */
    void measured(Reply reply) {
        tokensSent = reply.promptTokens();
    }

    /**
     * Makes room after a request was refused for length.
     *
     * <p>When nothing can be given up, the provider's own refusal is what the run ends on: it is
     * the root of what went wrong, and its trace is the one worth reading.</p>
     *
     * @param tooLong the refusal
     * @throws RuntimeException the provider's refusal, when nothing could be given up
     */
    void refused(PromptTooLong tooLong) {
        // The characters are the refused request's, so the tokens must be as well: the
        // provider's count, or none, which leaves the next request unmeasured.
        tokensSent = tooLong.promptTokens();
        if (!giveUpAfterRefusal(tooLong)) {
            throw tooLong.refusal();
        }
    }

    /**
     * Gives up older tool answers when the next request would carry more than the limit.
     *
     * <h2>Why the latest request decides</h2>
     *
     * <p>The average tokens per round of thinking trails the latest request by half a run, and a
     * round that reads without acting never reaches the point between rounds. Either would let a
     * request pass the model's context window with no compaction at all. So the next request is
     * measured, before every request: the latest one, as its reasoner counted it, and what was said
     * since, at the same tokens per character.</p>
     *
     * <h2>Why it goes down to half the limit</h2>
     *
     * <p>Every compaction rewrites turns already sent, so the provider cannot serve them from its
     * cache, and adds a statement of where the run stands. Going only just under the limit would
     * compact again a request or two later. Half the limit leaves room for several requests.</p>
     */
    void fitBeforeAsking() {
        if (tokensSent <= 0 || charactersSent <= 0) {
            return;
        }
        double perCharacter = (double) tokensSent / charactersSent;
        long   next         = Math.round(charactersNow() * perCharacter);
        long   limit        = limits.compactionTokens();
        if (next > limit) {
            compact(characters(next - limit / 2, perCharacter),
                    characters(next - limit, perCharacter));
        }
    }

    /**
     * Gives up older tool answers after a refusal for length.
     *
     * <p>The refusal's count, when there is one, sets the tokens per character. A refused request
     * is larger than the model's window, so giving up half of it brings it near half the window,
     * where compaction aims. Half is given up at least, because the limit may be larger than the
     * window, and because without a count half is the only measure the driver has.</p>
     *
     * @return whether anything was given up, so asking again can go differently
     */
    private boolean giveUpAfterRefusal(PromptTooLong tooLong) {
        long refused = tooLong.promptTokens();
        long half    = charactersSent / 2;
        long needed  = half;
        if (refused > 0 && charactersSent > 0) {
            double perCharacter = (double) refused / charactersSent;
            needed = Math.max(half, characters(refused - limits.compactionTokens() / 2,
                                               perCharacter));
        }
        return compact(needed, needed);
    }

    /**
     * Gives up the older tool answers and says where the world is instead.
     *
     * <p>The newest {@link HarnessLimits#keepRecentAnswers()} answers are kept while giving up the
     * older ones reaches the target. When it does not, the newer ones go as well, down to the
     * latest, until the request is back under the limit: the evidence the round is reasoning about
     * is worth less than a request the model refuses.</p>
     *
     * <h2>Why nothing is said when nothing was given up</h2>
     *
     * <p>A statement of where the run stands costs context, and appending one that gave nothing up
     * would be spending context to save context.</p>
     *
     * @param toTarget characters to give up to reach the target
     * @param toLimit  characters that have to go for the request to fit
     * @return whether anything was given up
     */
    private boolean compact(long toTarget, long toLimit) {
        // The statement is part of what the next request carries, so its room is made too.
        Turn       statement = Turn.harness(
                COMPACTED + "; the answers it gave up are still in the "
                + "ledger, the beliefs and the certificates, and can be asked for again. Where the "
                + "run stands now:" + BREAK + standing.get());
        long       room      = statement.text().length();
        Transcript cut       = transcript.compactedBy(toTarget + room, limits.keepRecentAnswers());
        if (transcript.characters() - cut.characters() < toLimit + room) {
            cut = transcript.compactedBy(toLimit + room, 1);
        }
        if (cut.squashed() == transcript.squashed()) {
            return false;
        }
        transcript = cut.superseding(COMPACTED, SUPERSEDED).plus(statement);
        watch.compacted(transcript.squashed());
        return true;
    }

    /** What the next request carries in characters: the instructions and the transcript. */
    private long charactersNow() {
        return system.length() + transcript.characters();
    }

    private static long characters(long tokens, double perCharacter) {
        return tokens <= 0 ? 0 : (long) Math.ceil(tokens / perCharacter);
    }
}
