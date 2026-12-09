package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.config.AiConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One fold of a transcript: a verbatim head, the pinned entries, and a verbatim tail, with one
 * marker in place of each run of entries given up.
 *
 * <p>Entries are taken back from the OLDEST end of the tail while the result is still over its
 * limit, so the most recent context survives longest. The entries of the turn being answered
 * always stay, and so does the newest entry.</p>
 *
 * <p>A marker an earlier fold wrote is counted for the entries it stands for, so a transcript folded
 * many times still says how much was given up in all.</p>
 *
 * <p>Not thread-safe as a whole, though it changes nothing it is given: one fold is made on one
 * thread. A {@link Folded} result is immutable.</p>
 */
final class TranscriptFold {

    /** Reads the count back out of a marker an earlier fold wrote; see {@link #marker}. */
    private static final Pattern MARKER = Pattern.compile(
            "^System: \\[(\\d{1,9}) earlier steps? omitted to stay within the model's context window\\.");

    private final List<String>           transcript;
    private final int[]                  pinned;
    /** The AI settings, which name the model whose tokens a fold is measured in. */
    private final AiConfig ai;
    /** How many of that model's tokens a text takes. */
    private final PromptSize             size;

    /**
     * @param transcript the transcript to fold; not modified
     * @param pinned     where the entries a fold never gives up are
     * @param ai         the AI settings, which name the model whose tokens a fold is measured in
     * @param size       how many of that model's tokens a text takes
     */
    TranscriptFold(List<String> transcript, int[] pinned, AiConfig ai,
                   PromptSize size) {
        this.transcript = Collections.unmodifiableList(new ArrayList<>(transcript));
        this.pinned     = pinned.clone();
        this.ai         = ai;
        this.size       = size;
    }

    /**
     * A folded transcript.
     *
     * @param entries what the model is shown
     * @param givenUp how many entries of the transcript it was made from are not in it, not counting
     *                the markers of earlier folds
     * @param pinned  where the entries a fold never gives up now are
     */
    record Folded(List<String> entries, int givenUp, int[] pinned) {

        Folded {
            entries = Collections.unmodifiableList(new ArrayList<>(entries));
            pinned  = pinned.clone();
        }

        /** @return where the pinned entries now are; a copy */
        @Override
        public int[] pinned() {
            return pinned.clone();
        }
    }

    /**
     * Folds the transcript until it is within {@code limit}, or nothing more can be given up.
     *
     * @param head     how many leading entries are kept verbatim
     * @param tail     how many trailing entries are kept while the limit allows
     * @param turnFrom where the entries of the turn being answered start
     * @param limit    the most tokens the folded transcript may cost
     * @return the folded transcript
     */
    Folded within(int head, int tail, int turnFrom, int limit) {
        int       size     = transcript.size();
        boolean[] fixed    = fixedEntries(head, turnFrom);
        boolean[] keep     = fixed.clone();
        int       tailFrom = Math.min(size, Math.max(head, size - tail));
        Arrays.fill(keep, tailFrom, size, true);

        Folded result = assemble(keep);
        int    next   = tailFrom;
        while (TranscriptCompactor.estimateTranscript(result.entries(), ai, this.size) > limit) {
            next = nextDroppable(keep, fixed, next);
            if (next == size) {
                break;
            }
            keep[next] = false;
            result     = assemble(keep);
        }
        return result;
    }

    /** The entries no fold gives up: the head, the pinned entries, and the turn being answered. */
    private boolean[] fixedEntries(int head, int turnFrom) {
        int       size  = transcript.size();
        boolean[] fixed = new boolean[size];
        Arrays.fill(fixed, 0, Math.min(head, size), true);
        for (int at : pinned) {
            if (at >= 0 && at < size) {
                fixed[at] = true;
            }
        }
        Arrays.fill(fixed, Math.max(0, Math.min(turnFrom, size - 1)), size, true);
        return fixed;
    }

    /** The first entry from {@code from} on that is kept and may be given up, or the size. */
    private static int nextDroppable(boolean[] keep, boolean[] fixed, int from) {
        int next = from;
        while (next < keep.length && (!keep[next] || fixed[next])) {
            next++;
        }
        return next;
    }

    /**
     * The entries that are kept, in order, with one marker in place of each run that is not.
     *
     * @param keep which entries stay
     * @return the folded transcript, and where its pinned entries now are
     */
    private Folded assemble(boolean[] keep) {
        List<String> entries = new ArrayList<>();
        int[]        movedTo = new int[transcript.size()];
        int          givenUp = 0;
        int          omitted = 0;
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
        return new Folded(entries, givenUp, pinnedAfter(movedTo, transcript.size() - entries.size()));
    }

    /**
     * Where the pinned entries are once the fold is made.
     *
     * <p>A pinned entry inside the transcript is always kept. One past its end is not written yet,
     * and it will arrive as many places earlier as the fold removed.</p>
     */
    private int[] pinnedAfter(int[] movedTo, int removed) {
        int[] moved = new int[pinned.length];
        for (int p = 0; p < pinned.length; p++) {
            int at = pinned[p];
            moved[p] = at < transcript.size() ? movedTo[at] : at - removed;
        }
        return moved;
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
}
