package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.OutputFormatter;
import com.eonmux.cadetcoder.ai.ContextWindow;
import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.config.ConfigManager;
import com.eonmux.cadetcoder.config.Configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /** Reads the count back out of a marker an earlier fold wrote; see {@link #marker}. */
    private static final Pattern MARKER = Pattern.compile(
            "^System: \\[(\\d{1,9}) earlier steps? omitted to stay within the model's context window\\.");

    private int compactions;

    /** Where, in the transcript as it now stands, the entries a fold never gives up are. */
    private int[] pinned = new int[0];

    /** A compactor that keeps the configured head and tail, and nothing else in particular. */
    public TranscriptCompactor() {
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
     * @return the compactor
     */
    static TranscriptCompactor forRun(int sessionEntries, int openingEntries) {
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
        TranscriptCompactor compactor = new TranscriptCompactor();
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
     * @return the trigger share of the input budget, in tokens
     */
    public static long triggerTokens() {
        Configuration.CompactionConfig settings = settings();
        double share = settings == null ? new Configuration.CompactionConfig().getTrigger()
                                        : settings.getTrigger();
        return Math.max(1L, (long) (share * PromptBudget.tokens()));
    }

    /**
     * Folds {@code transcript} in place when the prompt has grown past the trigger.
     *
     * <h2>What the system prompt has to do with it</h2>
     *
     * <p>The budget is for the whole prompt, and the trigger was measured against the whole prompt
     * -- system half included -- while the fold itself worked to a limit that counted the
     * transcript alone. On a large system prompt the two disagree by exactly the size of it, so a
     * fold could reach its target, report the tokens it had reclaimed, and hand back a prompt still
     * over the window. Nothing measured the total again afterwards, so the first anyone heard of it
     * was the provider's 400, which is terminal. The system prompt is therefore counted in the
     * fold's limit and the total is checked once the fold is done.</p>
     *
     * <h2>Why a run going in circles is folded only when it has to be</h2>
     *
     * <p>Rewriting history under a model that is repeating itself removes the context that would
     * let it notice. That is a reason to wait while the prompt still fits, and no reason at all
     * once it does not: the request would be refused and the run would end.</p>
     *
     * @param transcript    the run's transcript; modified in place when compaction happens
     * @param systemPrompt  the system half of the prompt, which counts against the same budget
     * @param safeToCompact whether the run is in a state where rewriting history is sensible
     * @return a description of what was folded, and of what it could not fit, or {@code null} when
     *         nothing was done
     */
    public String compactIfNeeded(List<String> transcript, String systemPrompt,
                                  boolean safeToCompact) {
        return compactIfNeeded(transcript, systemPrompt, safeToCompact,
                               transcript == null ? 0 : transcript.size() - 1);
    }

    /**
     * Folds {@code transcript} in place when the prompt has grown past the trigger, keeping the
     * turn being answered whole.
     *
     * @param transcript    the run's transcript; modified in place when compaction happens
     * @param systemPrompt  the system half of the prompt, which counts against the same budget
     * @param safeToCompact whether the run is in a state where rewriting history is sensible
     * @param turnFrom      where the entries of the turn being answered start; a message the
     *                      person sent can follow the step's prompt, so the newest entry alone
     *                      is not the whole of it
     * @return a description of what was folded, or {@code null} when nothing was done
     */
    public String compactIfNeeded(List<String> transcript, String systemPrompt,
                                  boolean safeToCompact, int turnFrom) {
        Configuration.CompactionConfig settings = settings();
        if (transcript == null || transcript.isEmpty() || settings == null
            || !settings.isEnabled()) {
            return null;
        }
        int budget = PromptBudget.tokens();
        int system = PromptSize.tokens(systemPrompt);
        int before = estimateTranscript(transcript);
        if (system + before < settings.getTrigger() * budget) {
            return null;
        }
        boolean fits = system + before <= budget;
        if (fits && !safeToCompact) {
            return null;
        }
        return fold(transcript, settings, budget, system, before, fits, turnFrom);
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
        return fitAfterRefusal(transcript, systemPrompt,
                               transcript == null ? 0 : transcript.size() - 1);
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
        Configuration.CompactionConfig settings = settings();
        if (transcript == null || transcript.isEmpty() || settings == null
            || !settings.isEnabled()) {
            return null;
        }
        return fold(transcript, settings, PromptBudget.tokens(),
                    PromptSize.tokens(systemPrompt), estimateTranscript(transcript), false,
                    turnFrom);
    }

    /**
     * Folds the transcript when a fold reclaims anything worth having.
     *
     * @param fits whether the prompt fits as it is, which makes a small reclaim not worth the cache
     */
    private String fold(List<String> transcript, Configuration.CompactionConfig settings,
                        int budget, int system, int before, boolean fits, int turnFrom) {
        int head = Math.max(0, settings.getKeepHeadEntries());
        int tail = Math.max(1, settings.getKeepTailEntries());
        if (transcript.size() <= head + tail) {
            // Nothing in the middle to fold: the head and tail alone are the whole transcript.
            return cannotFit(system + before, budget);
        }

        Fold folded = folded(transcript, head, tail, budget, settings.getTarget(), system,
                             turnFrom);
        int  after  = estimateTranscript(folded.entries());
        if (after >= before || (fits && after > before * (1.0 - MINIMUM_RECLAIM))) {
            // Either the fold reclaims nothing, or the prompt fits without it and the saving is
            // too small to be worth the cache.
            return cannotFit(system + before, budget);
        }

        int dropped = folded.givenUp();
        transcript.clear();
        transcript.addAll(folded.entries());
        pinned = folded.pinned();
        compactions++;

        String summary = dropped + " earlier step" + (dropped == 1 ? "" : "s") + " folded, ~"
                         + (before - after) + " tokens reclaimed";
        return system + after <= budget ? summary
                                        : summary + "; still " + measured(system + after, budget);
    }

    /**
     * Leaves the transcript as it is, and says plainly when the prompt is still too big to send.
     *
     * <p>Silence here was the whole of the problem: a prompt that did not fit was handed back
     * unchanged with {@code null} meaning "nothing to report", and the next thing that happened was
     * a 400 the retry policy will not repeat, which ends the run and loses the task. Being over the
     * TRIGGER is ordinary and says nothing worth printing; being over the BUDGET is the request
     * that cannot be sent, and the person watching is the only one who can do anything about it.</p>
     *
     * <p>The window is named as well as the excess, because the two failures this line covers look
     * identical without it: a transcript that has genuinely grown too long, and a window that was
     * assumed because the model is served through a gateway the catalog does not list.</p>
     *
     * @param promptTokens the whole prompt as it stands
     * @param budget       what it has to fit inside
     * @return {@code null}, because nothing was folded
     */
    static String cannotFit(int promptTokens, int budget) {
        if (promptTokens > budget) {
            ContextWindow.Window window = ContextWindow.current();
            OutputFormatter.printWarning(
                    "Cannot make this request fit: " + measured(promptTokens, budget) + ". "
                    + whereTheLimitComesFrom(window));
            OutputFormatter.printInfo(whatToDoAboutIt(window));
        }
        return null;
    }

    /**
     * The limit's provenance, in one sentence.
     *
     * @param window the input window and where its figure came from
     * @return the sentence to print under the measurement
     */
    static String whereTheLimitComesFrom(ContextWindow.Window window) {
        int reserve = PromptBudget.replyReserveTokens(window.tokens());
        return "The limit is the " + count(window.tokens()) + "-token input window ("
               + window.source() + ") less " + count(reserve) + " held back for the reply and "
               + count(PromptBudget.SAFETY_MARGIN_TOKENS) + " for measurement error.";
    }

    /**
     * What the person reading can do, named in the order they should try it.
     *
     * <p>A window that was assumed is a setting away from being right, and saying so is the whole
     * point of naming the source above. A window that is already the model's own leaves only the
     * transcript, so that is what is offered instead.</p>
     *
     * @param window the input window and where its figure came from
     * @return the line to print
     */
    static String whatToDoAboutIt(ContextWindow.Window window) {
        if (window.source().startsWith("assumed")) {
            return "Run '" + CommandUsage.prefix() + "models context <tokens>' with the window "
                   + "this model really has, or start a new session to begin from an empty "
                   + "transcript.";
        }
        return "Start a new session to begin from an empty transcript, or run '"
               + CommandUsage.prefix() + "models context <tokens>' if this model takes more than "
               + "the figure above.";
    }

    /**
     * The prompt and the limit it has to fit inside, as one phrase.
     *
     * <h2>Why both numbers are printed</h2>
     *
     * <p>This used to say only how far over the prompt was. "About 4,068 tokens over what the
     * model will take" is true of a run that has gone on too long and of a window the tool merely
     * assumed, and it gives the reader nothing to compare: 4,068 over a limit of 900,000 is a long
     * session, and 4,068 over a limit of 3,584 is a limit that is wrong. Printing the pair says
     * which of the two it is at a glance.</p>
     *
     * @param promptTokens the whole prompt as it stands
     * @param budget       what it has to fit inside
     * @return e.g. {@code "about 7,652 tokens of prompt against a limit of 3,584"}
     */
    static String measured(int promptTokens, int budget) {
        return "about " + count(promptTokens) + " tokens of prompt against a limit of "
               + count(budget);
    }

    /** A token count with thousands separated, because these numbers are read, not calculated. */
    private static String count(int tokens) {
        return String.format("%,d", tokens);
    }

    /**
     * A folded transcript.
     *
     * @param entries what the model is shown
     * @param givenUp how many entries of the transcript it was made from are not in it, not counting
     *                the markers of earlier folds
     * @param pinned  where the entries a fold never gives up now are
     */
    private record Fold(List<String> entries, int givenUp, int[] pinned) {
    }

    /**
     * Builds the folded transcript: a verbatim head, the pinned entries, and a verbatim tail, with
     * one marker in place of each run of entries given up.
     *
     * <p>Entries are taken back from the OLDEST end of the tail while the result is still over
     * target, so the most recent context survives longest. The entries of the turn being answered
     * always stay, and so does the newest entry.</p>
     *
     * @param turnFrom     where the entries of the turn being answered start
     * @param systemTokens the system prompt's share of the budget, which the transcript does not
     *                     get to spend; counting the transcript alone against the target left a
     *                     fold satisfied while the prompt it belonged to was still too big
     */
    private Fold folded(List<String> transcript, int head, int tail, int budget, double target,
                        int systemTokens, int turnFrom) {
        int       size  = transcript.size();
        boolean[] keep  = new boolean[size];
        boolean[] fixed = new boolean[size];
        for (int i = 0; i < Math.min(head, size); i++) {
            keep[i]  = true;
            fixed[i] = true;
        }
        for (int at : pinned) {
            if (at >= 0 && at < size) {
                keep[at]  = true;
                fixed[at] = true;
            }
        }
        for (int i = Math.max(0, Math.min(turnFrom, size - 1)); i < size; i++) {
            keep[i]  = true;
            fixed[i] = true;
        }
        int tailFrom = Math.max(head, size - tail);
        for (int i = tailFrom; i < size; i++) {
            keep[i] = true;
        }

        // Still over target: give up more of the tail's oldest entries, keeping the newest.
        int  limit  = Math.max(0, (int) (target * budget) - systemTokens);
        Fold result = assemble(transcript, keep);
        int  next   = tailFrom;
        while (estimateTranscript(result.entries()) > limit) {
            while (next < size && (!keep[next] || fixed[next])) {
                next++;
            }
            if (next == size) {
                break;
            }
            keep[next] = false;
            result     = assemble(transcript, keep);
        }
        return result;
    }

    /**
     * The entries that are kept, in order, with one marker in place of each run that is not.
     *
     * @param transcript the transcript being folded
     * @param keep       which of its entries stay
     * @return the folded transcript, and where its pinned entries now are
     */
    private Fold assemble(List<String> transcript, boolean[] keep) {
        List<String> entries  = new ArrayList<>();
        int[]        movedTo  = new int[transcript.size()];
        int          givenUp  = 0;
        int          omitted  = 0;
        for (int i = 0; i < transcript.size(); i++) {
            String entry = transcript.get(i);
            if (!keep[i]) {
                int earlier = omittedBy(entry);
                omitted += earlier > 0 ? earlier : 1;
                givenUp += earlier > 0 ? 0 : 1;
                continue;
            }
            if (omitted > 0) {
                entries.add(marker(omitted));
                omitted = 0;
            }
            movedTo[i] = entries.size();
            entries.add(entry);
        }
        if (omitted > 0) {
            entries.add(marker(omitted));
        }
        // A pinned entry inside the transcript is always kept. One past its end is not written yet,
        // and it will arrive as many places earlier as the fold removed.
        int   removed = transcript.size() - entries.size();
        int[] moved   = new int[pinned.length];
        for (int p = 0; p < pinned.length; p++) {
            int at = pinned[p];
            moved[p] = at < transcript.size() ? movedTo[at] : at - removed;
        }
        return new Fold(entries, givenUp, moved);
    }

    /**
     * What stands in place of the entries the fold gave up.
     *
     * @param omitted how many entries are not in the folded transcript
     * @return the marker line
     */
    private static String marker(int omitted) {
        return "System: [" + omitted + " earlier step" + (omitted == 1 ? "" : "s")
               + " omitted to stay within the model's context window. The work they"
               + " describe was done; the steps below continue from it.]";
    }

    /**
     * How many entries an earlier fold's marker stands for.
     *
     * @param entry a transcript entry
     * @return the count the marker states, or {@code 0} when the entry is not a marker
     */
    private static int omittedBy(String entry) {
        Matcher marker = entry == null ? null : MARKER.matcher(entry);
        return marker != null && marker.find() ? Integer.parseInt(marker.group(1)) : 0;
    }

    /** @return the estimated token cost of the transcript as it would be rendered */
    static int estimateTranscript(List<String> transcript) {
        String model = PromptSize.configuredModel();
        int    total = 0;
        for (String entry : transcript) {
            total += PromptSize.tokens(model, entry);
        }
        return total;
    }

    private static Configuration.CompactionConfig settings() {
        try {
            return ConfigManager.getInstance().getConfig().getCompaction();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
