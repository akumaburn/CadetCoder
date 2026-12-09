package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.CompactionConfig;

import java.util.List;
import java.util.TreeSet;

/**
 * Folds a long run's transcript down so it keeps fitting in the model's input window.
 *
 * <h2>Why this is rare rather than eager</h2>
 *
 * <p>The prompt is the transcript, rendered verbatim, and it is append-only precisely so a provider
 * can serve the unchanged head from cache. Compaction rewrites that head, so it throws the cache
 * away: on a measured 90-96% shared prefix, one compaction costs the equivalent of many ordinary
 * turns of new-token spend, paid in a single request.</p>
 *
 * <p>It is still worth having, because not compacting does not degrade gracefully. An over-length
 * prompt is a 400, which is terminal — the retry policy will not repeat it — so the run ends and the
 * whole task is lost. A rare, expensive request beats that.</p>
 *
 * <h2>How a prompt is measured</h2>
 *
 * <p>In the configured model's own tokens, through {@link PromptSize}, once its provider counts
 * one prompt. The standard four characters per token undercounts a tokenizer that splits code and
 * logs finer, and a limit measured with it is reached after the model's real limit. A refusal the
 * estimate does not foresee is still answered: {@link #fitAfterRefusal} folds on the provider's
 * word, and the loop asks again.</p>
 *
 * <p>Two consequences follow directly and shape everything below: a verbatim HEAD is preserved, so
 * the system prompt plus that head stay cache-eligible rather than only the system prompt; and the
 * target sits far below the trigger, so a run compacts once every several turns rather than every
 * turn.</p>
 *
 * <h2>What it does, and does not, do</h2>
 *
 * <p>Entries are dropped, not summarised. Asking the model to summarise costs a request at exactly
 * the moment the run is largest and most valuable, can fail, and — worse — can succeed while quietly
 * dropping the one fact that mattered, laundering model prose into the transcript as though it were
 * record. Dropping is safe here for a specific reason: the anti-repeat memory does not live in the
 * transcript. {@code ActionLoopGuard} and the action history live in the context map, so "I already
 * ran that and it produced nothing new" survives a compaction even when the entry that showed it is
 * gone.</p>
 *
 * <h2>What a fold never gives up</h2>
 *
 * <p>A run in a restored session does not start its transcript with its own words. The restored
 * conversation comes first, then what an interrupted run did when this run carries it on, and only
 * then the turn that states this run's task. A head counted from the start of the transcript then
 * keeps the oldest restored entries and lets the task fall into the middle, where it is folded
 * away. The model is left with the end of the work and no statement of what the work is for. The
 * same happens in any run when the head is set to nothing. A compactor made with
 * {@link #forRun} therefore keeps the turn that opened the run, and the line that closes each part
 * of what came before it, whatever the head is. It tracks where those entries move to as the
 * transcript is folded.</p>
 *
 * <p>Not thread-safe: one compactor belongs to one run, whose turns are taken one at a time.</p>
 */
public final class TranscriptCompactor {

    /**
     * Reduction below which a fold the prompt does not need is not applied.
     *
     * <p>A fold rewrites the prompt's prefix and throws the provider-side cache away. When the
     * prompt fits without it and the fold would reclaim less than this share, the cache is worth
     * more than the saving, and the transcript is left as it is. When the prompt does not fit, any
     * reclaim is applied: the alternative is a request the provider refuses.</p>
     *
     * <h2>Why nothing is switched off for the rest of the run</h2>
     *
     * <p>A turn whose fold cannot help says nothing about a later turn: the run keeps growing, and
     * a later transcript has a middle to fold. Measuring a fold costs no request, so it is measured
     * again on every turn past the trigger, and applied only when it is needed or worth having.</p>
     */
    static final double MINIMUM_RECLAIM = 0.20;

    /** The AI settings, which name the model whose windows and tokens a prompt is measured in. */
    private final AiConfig         ai;
    /** How many tokens a prompt may take, which a fold makes room within. */
    private final PromptBudget                   budget;
    /** The compaction settings: whether to fold, when, and what each fold keeps. */
    private final CompactionConfig compaction;

    private int compactions;

    /** Where, in the transcript as it now stands, the entries a fold never gives up are. */
    private int[] pinned = new int[0];

    /**
     * A compactor that keeps the configured head and tail, and nothing else in particular.
     *
     * @param model      the model a prompt is measured for, and the budget it is held to
     * @param compaction the compaction settings, read on every turn so a change takes effect on
     *                   the next one
     */
    public TranscriptCompactor(ModelAccess model, CompactionConfig compaction) {
        this.ai         = model.ai();
        this.budget     = model.budget();
        this.compaction = compaction;
    }

    /**
     * A compactor for one run, which never folds away the turn that opened it.
     *
     * <p>The transcript opens with what the run did not write: a restored session's conversation,
     * then an interrupted run's, each of which ends with a line that says where it ends. The run's
     * own first turn follows, and it states the task. Those closing lines and that first turn are
     * kept by every fold.</p>
     *
     * @param sessionEntries how many entries of a restored session lead the transcript
     * @param openingEntries how many entries lead the transcript before the run's own, the
     *                       session's included
     * @param model          the model a prompt is measured for, and the budget it is held to
     * @param compaction     the compaction settings
     * @return the compactor
     */
    static TranscriptCompactor forRun(int sessionEntries, int openingEntries, ModelAccess model,
                                      CompactionConfig compaction) {
        TreeSet<Integer> kept = new TreeSet<>();
        if (sessionEntries > 0) {
            kept.add(sessionEntries - 1);
        }
        if (openingEntries > sessionEntries) {
            kept.add(openingEntries - 1);
        }
        // A turn is two entries: what was put to the model and what came back, or what a step
        // reported and the prompt it led to.
        kept.add(openingEntries);
        kept.add(openingEntries + 1);
        TranscriptCompactor compactor = new TranscriptCompactor(model, compaction);
        compactor.pinned = kept.stream().mapToInt(Integer::intValue).toArray();
        return compactor;
    }

    /**
     * Keeps entries out of every later fold.
     *
     * <p>For a turn a step sends of its own: chat's first analysis puts the person's request to the
     * model, and a chat opened without one asks for it first, so the request can arrive turns after
     * the run began.</p>
     *
     * @param from        the first entry to keep
     * @param toExclusive one past the last
     */
    void keepEntries(int from, int toExclusive) {
        TreeSet<Integer> kept = new TreeSet<>();
        for (int at : pinned) {
            kept.add(at);
        }
        for (int at = Math.max(0, from); at < toExclusive; at++) {
            kept.add(at);
        }
        pinned = kept.stream().mapToInt(Integer::intValue).toArray();
    }

    /** @return how many times this run has compacted */
    public int compactions() {
        return compactions;
    }

    /**
     * The size at which a prompt is made smaller.
     *
     * @param model      the model whose budget it is a share of
     * @param compaction the compaction settings, which give the share
     * @return the trigger share of the input budget, in tokens
     */
    public static long triggerTokens(ModelAccess model, CompactionConfig compaction) {
        return Math.max(1L, (long) (compaction.getTrigger() * model.budget().tokens(model.ai())));
    }

    /** When a fold may be made. */
    private enum Occasion {
        /** Whenever the prompt has grown past the trigger. */
        PAST_THE_TRIGGER,
        /** Only when the prompt would not fit without it. */
        OVER_THE_BUDGET
    }

    /**
     * Folds {@code transcript} in place when the prompt has grown past the trigger.
     *
     * <h2>What the system prompt has to do with it</h2>
     *
     * <p>The budget is for the whole prompt, and the trigger is measured against the whole prompt
     * -- system half included -- so the fold's limit counts the system prompt too, and the total is
     * checked once the fold is done. A fold that counted the transcript alone could reach its target
     * and still hand back a prompt over the window, and the first anyone heard of it would be the
     * provider's refusal, which is terminal.</p>
     *
     * @param transcript   the run's transcript; modified in place when compaction happens
     * @param systemPrompt the system half of the prompt, which counts against the same budget
     * @return a description of what was folded, and of what it could not fit, or {@code null} when
     *         nothing was done
     */
    public String compactIfNeeded(List<String> transcript, String systemPrompt) {
        return compactIfNeeded(transcript, systemPrompt, lastEntryOf(transcript));
    }

    /**
     * Folds {@code transcript} in place when the prompt has grown past the trigger, keeping the
     * turn being answered whole.
     *
     * @param transcript   the run's transcript; modified in place when compaction happens
     * @param systemPrompt the system half of the prompt, which counts against the same budget
     * @param turnFrom     where the entries of the turn being answered start; a message the person
     *                     sent can follow the step's prompt, so the newest entry alone is not the
     *                     whole of it
     * @return a description of what was folded, or {@code null} when nothing was done
     */
    public String compactIfNeeded(List<String> transcript, String systemPrompt, int turnFrom) {
        return compact(transcript, systemPrompt, turnFrom, Occasion.PAST_THE_TRIGGER);
    }

    /**
     * Folds {@code transcript} in place only when the prompt would not fit without it.
     *
     * <p>For a run going in circles: rewriting history under a model that is repeating itself
     * removes the context that would let it notice. That is a reason to wait while the prompt still
     * fits, and no reason at all once it does not: the request would be refused and the run would
     * end.</p>
     *
     * @param transcript   the run's transcript; modified in place when compaction happens
     * @param systemPrompt the system half of the prompt, which counts against the same budget
     * @return a description of what was folded, or {@code null} when nothing was done
     */
    public String compactIfItWillNotFit(List<String> transcript, String systemPrompt) {
        return compactIfItWillNotFit(transcript, systemPrompt, lastEntryOf(transcript));
    }

    /**
     * {@link #compactIfItWillNotFit(List, String)}, keeping the turn being answered whole.
     *
     * @param transcript   the run's transcript; modified in place when compaction happens
     * @param systemPrompt the system half of the prompt, which counts against the same budget
     * @param turnFrom     where the entries of the turn being answered start
     * @return a description of what was folded, or {@code null} when nothing was done
     */
    public String compactIfItWillNotFit(List<String> transcript, String systemPrompt,
                                        int turnFrom) {
        return compact(transcript, systemPrompt, turnFrom, Occasion.OVER_THE_BUDGET);
    }

    /** Folds the transcript when the occasion calls for it. */
    private String compact(List<String> transcript, String systemPrompt, int turnFrom,
                           Occasion occasion) {
        CompactionConfig settings = enabledSettings(transcript);
        if (settings == null) {
            return null;
        }
        Prompt prompt = measured(transcript, systemPrompt, turnFrom);
        if (prompt.total() < settings.getTrigger() * prompt.budget()) {
            return null;
        }
        boolean fits = prompt.total() <= prompt.budget();
        if (fits && occasion == Occasion.OVER_THE_BUDGET) {
            return null;
        }
        return fold(transcript, settings, prompt, fits ? MINIMUM_RECLAIM : 0.0);
    }

    /**
     * Folds {@code transcript} in place after the provider refused the prompt as too long.
     *
     * <p>The refusal is the provider's own count, so the fold is made whatever the estimate says:
     * below the trigger, and while the model repeats itself. The fold aims at the same target as
     * any other.</p>
     *
     * @param transcript   the run's transcript; modified in place when compaction happens
     * @param systemPrompt the system half of the prompt, which counts against the same budget
     * @return a description of what was folded, or {@code null} when nothing could be
     */
    public String fitAfterRefusal(List<String> transcript, String systemPrompt) {
        return fitAfterRefusal(transcript, systemPrompt, lastEntryOf(transcript));
    }

    /**
     * Folds {@code transcript} in place after a refusal for length, keeping the turn being
     * answered whole.
     *
     * @param transcript   the run's transcript; modified in place when compaction happens
     * @param systemPrompt the system half of the prompt, which counts against the same budget
     * @param turnFrom     where the entries of the turn being answered start
     * @return a description of what was folded, or {@code null} when nothing could be
     */
    public String fitAfterRefusal(List<String> transcript, String systemPrompt, int turnFrom) {
        CompactionConfig settings = enabledSettings(transcript);
        if (settings == null) {
            return null;
        }
        return fold(transcript, settings, measured(transcript, systemPrompt, turnFrom), 0.0);
    }

    /** @return the index of the transcript's newest entry, the turn a caller did not name */
    private static int lastEntryOf(List<String> transcript) {
        return transcript == null ? 0 : transcript.size() - 1;
    }

    /** @return the compaction settings, or {@code null} when there is nothing to fold or no folding */
    private CompactionConfig enabledSettings(List<String> transcript) {
        if (transcript == null || transcript.isEmpty()) {
            return null;
        }
        return compaction.isEnabled() ? compaction : null;
    }

    /** @return the prompt as it stands, measured in the configured model's tokens */
    private Prompt measured(List<String> transcript, String systemPrompt, int turnFrom) {
        return new Prompt(budget.tokens(ai), budget.size().tokens(ai, systemPrompt),
                          estimateTranscript(transcript, ai, budget.size()), turnFrom);
    }

    /**
     * A prompt as measured before a fold.
     *
     * @param budget   what the whole prompt has to fit inside
     * @param system   the system half's share of it
     * @param before   the transcript's share of it
     * @param turnFrom where the entries of the turn being answered start
     */
    private record Prompt(int budget, int system, int before, int turnFrom) {

        int total() {
            return system + before;
        }
    }

    /**
     * Folds the transcript when the fold reclaims enough to be worth having.
     *
     * @param minimumReclaim the share of the transcript a fold has to reclaim to be applied; a
     *                       prompt that fits as it is makes a small reclaim not worth the cache
     */
    private String fold(List<String> transcript, CompactionConfig settings,
                        Prompt prompt, double minimumReclaim) {
        int head = Math.max(0, settings.getKeepHeadEntries());
        int tail = Math.max(1, settings.getKeepTailEntries());
        if (transcript.size() <= head + tail) {
            // Nothing in the middle to fold: the head and tail alone are the whole transcript.
            new PromptOverLimitNotice(budget).warnIfOver(prompt.total(), prompt.budget(), ai);
            return null;
        }
        int limit = Math.max(0, (int) (settings.getTarget() * prompt.budget()) - prompt.system());
        TranscriptFold.Folded folded = new TranscriptFold(transcript, pinned, ai, budget.size())
                .within(head, tail, prompt.turnFrom(), limit);
        int after = estimateTranscript(folded.entries(), ai, budget.size());
        if (after >= prompt.before() || after > prompt.before() * (1.0 - minimumReclaim)) {
            // Either the fold reclaims nothing, or the prompt fits without it and the saving is
            // too small to be worth the cache.
            new PromptOverLimitNotice(budget).warnIfOver(prompt.total(), prompt.budget(), ai);
            return null;
        }
        return applied(transcript, folded, prompt, after);
    }

    /** Puts a fold in place of the transcript, and says what it came to. */
    private String applied(List<String> transcript, TranscriptFold.Folded folded, Prompt prompt,
                           int after) {
        int dropped = folded.givenUp();
        transcript.clear();
        transcript.addAll(folded.entries());
        pinned = folded.pinned();
        compactions++;

        String summary = dropped + " earlier step" + (dropped == 1 ? "" : "s") + " folded, ~"
                         + (prompt.before() - after) + " tokens reclaimed";
        int    total   = prompt.system() + after;
        return total <= prompt.budget()
               ? summary
               : summary + "; still " + PromptOverLimitNotice.measured(total, prompt.budget());
    }

    /**
     * @param transcript the transcript
     * @param ai         the AI settings, which name the model whose tokens are counted
     * @param size       how many of that model's tokens a text takes
     * @return the estimated token cost of the transcript as it would be rendered
     */
    static int estimateTranscript(List<String> transcript, AiConfig ai,
                                  PromptSize size) {
        String model = PromptSize.configuredModel(ai);
        int    total = 0;
        for (String entry : transcript) {
            total += size.tokens(model, entry);
        }
        return total;
    }
}
