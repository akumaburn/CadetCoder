package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.BoundedCache;
import com.eonmux.cadetcoder.util.Ticker;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.Optional;

/**
 * Where walks of the project found the files a model named without a path, and which names they
 * did not find.
 *
 * <h2>Why the walk's result is remembered, misses included</h2>
 *
 * <p>The walk covers the project, and a run that keeps asking for a file that is not there would
 * repeat it every time. Remembering the absence is the point: the second question about a missing
 * file costs nothing.</p>
 *
 * <h2>What invalidates an answer</h2>
 *
 * <p>A file that was found is believed only while it is still at that path, which is one question
 * to the filesystem each time it is recalled. An absence is believed for
 * {@link #MISS_TTL_MILLIS}: believing a miss for the life of the process is only safe for a project
 * that does not change -- and this tool writes files. An agent that asks for a file at one step,
 * creates it at another and names it again later would be told the project has no such file, from
 * an answer recorded before the file existed.</p>
 *
 * <h2>Who owns it, and how large it grows</h2>
 *
 * <p>The program builds one for a run and hands it to every chat that resolves the paths in a
 * model's actions, because the project does not change per command instance. It holds at most
 * {@link #MOST_REMEMBERED} answers and gives up the least recently used to make room, so a long
 * session cannot grow it without limit.</p>
 *
 * <p>Thread-safe: commands run on more than one thread, and the answers are held in a synchronized
 * bounded map.</p>
 */
public final class FileSearchMemory {

    /** Answers retained before the least recently used is dropped. */
    static final int MOST_REMEMBERED = 100;

    /**
     * How long "the project has no file of that name" is believed before the walk is repeated.
     *
     * <p>Long enough that a burst of questions about the same missing file still costs one walk,
     * which is what the memory is for; short enough that nothing the run itself created stays
     * invisible.</p>
     */
    static final long MISS_TTL_MILLIS = 5_000L;

    /** {@link #MISS_TTL_MILLIS}, in the ticker's unit. */
    private static final long MISS_TTL_NANOS = TimeUnit.MILLISECONDS.toNanos(MISS_TTL_MILLIS);

    /**
     * What a walk found, and when.
     *
     * @param path          where the file is, or {@code null} for a remembered absence
     * @param walkedAtNanos when the walk was made, as the memory's ticker read then
     */
    record Answer(String path, long walkedAtNanos) {
    }

    /** Answers by the directory walked and the name looked for. */
    private final BoundedCache<String, Answer> answers = new BoundedCache<>(MOST_REMEMBERED);

    /** What a walk is stamped with, and a remembered absence is aged against. */
    private final Ticker ticker;

    /** @param ticker what a walk is stamped with, and a remembered absence is aged against */
    public FileSearchMemory(Ticker ticker) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    /**
     * The answer a walk gave, when it can still be true.
     *
     * @param key the directory walked and the name looked for
     * @return the answer, or empty when there is none or it can no longer be trusted
     */
    Optional<Answer> recall(String key) {
        long now = ticker.nanos();
        return answers.get(key).filter(remembered -> stillTrue(remembered, now));
    }

    /**
     * Remembers what a walk found, as of now.
     *
     * @param key  the directory walked and the name looked for
     * @param path where the file is, or {@code null} when the walk found none
     */
    void remember(String key, String path) {
        answers.put(key, new Answer(path, ticker.nanos()));
    }

    /**
     * Whether a remembered walk can still be the answer.
     *
     * @param remembered what the last walk found, and when
     * @param now        the ticker's reading now
     * @return true when a found file is still at that path, or an absence is recent enough to trust
     */
    private static boolean stillTrue(Answer remembered, long now) {
        if (remembered.path() == null) {
            return now - remembered.walkedAtNanos() < MISS_TTL_NANOS;
        }
        return Files.exists(Paths.get(remembered.path()));
    }
}
