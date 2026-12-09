package com.eonmux.cadetcoder.build;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Whether a newer build is sitting in the releases of the repository this build came from.
 *
 * <h2>What is compared, and what answers the question</h2>
 *
 * <p>{@link Release#isNewerThan(String, java.time.Instant)} holds the rule; this class only asks.
 * The program asks the GitHub API's {@code releases/latest} for the repository stamped into
 * {@link BuildInfo}, answered with the release's tag, its commit, its published time and the
 * download addresses of the jar and its checksum; see {@link ReleaseSource#origin()}.</p>
 *
 * <h2>Why the start-up notice is cached and always quiet</h2>
 *
 * <p>The notice is a convenience the user never asked for on that particular morning, and it runs
 * in front of every command. So it is asked at most once a day, the answer is kept in the base
 * directory for the next start to read without asking again, and every way the ask can fail -- no
 * network, no repository, no answer -- leaves the start-up exactly as it was, one line shorter.
 * Only {@code update check}, which the user asked for, reports loudly.</p>
 *
 * <p>Thread-safe: it holds no state of its own beyond its two collaborators, which are.</p>
 */
public final class UpdateCheck {

    /** How long a cached answer stands in for a fresh one. */
    private static final Duration NOTICE_CACHE_TTL = Duration.ofHours(24);

    /** What a check concluded. */
    public enum State { NEWER_AVAILABLE, UP_TO_DATE, UNKNOWN }

    /**
     * @param state   what the comparison concluded
     * @param release the release the check looked at, or {@code null} when it reached none
     * @param reason  what a {@code UNKNOWN} answer is short of, in words for the user
     */
    public record Result(State state, Release release, String reason) {
    }

    /** Where the latest release is asked for. */
    private final ReleaseSource releases;

    /** What decides whether a cached answer is still fresh, and stamps a new one. */
    private final Clock clock;

    /**
     * @param releases where the latest release is asked for
     * @param clock    what decides whether a cached answer is still fresh
     */
    public UpdateCheck(ReleaseSource releases, Clock clock) {
        this.releases = Objects.requireNonNull(releases, "releases");
        this.clock    = Objects.requireNonNull(clock, "clock");
    }

    /**
     * The whole question, asked once: what the latest release is, and whether installing it would
     * move this build forward.
     *
     * @return the result; {@code UNKNOWN} carries the reason in words for the user
     */
    public Result checkNow() {
        BuildInfo local = BuildInfo.current();
        if (!local.canBeChecked()) {
            return new Result(State.UNKNOWN, null,
                              "this build does not record the commit, time or repository it was"
                              + " made from, so there is nothing to compare a release against");
        }
        ReleaseSource.Answer answer  = releases.latest();
        Release              release = answer.release();
        if (release == null) {
            if (answer.refusal() != null) {
                return new Result(State.UNKNOWN, null, answer.refusal());
            }
            return new Result(State.UNKNOWN, null,
                              "no release could be reached at " + local.repo()
                              + " -- it may have none yet, or the network may be down");
        }
        if (release.isNewerThan(local.commit(), local.time())) {
            return new Result(State.NEWER_AVAILABLE, release, null);
        }
        return new Result(State.UP_TO_DATE, release, null);
    }

    /**
     * The one start-up line, when a newer build is sitting there.
     *
     * <p>Cached for a day, quiet in every failure, and skipped when the command the user asked
     * for is {@code update} itself -- which answers the same question in full a moment later.</p>
     *
     * <p>The notice is optional: a defect anywhere in it is written to the debug log, and the
     * command the user asked for runs as if there were no newer build.</p>
     *
     * @param baseDir the base directory, where the answer is kept between start-ups
     */
    public void printNotice(Path baseDir) {
        try {
            noticeFromCacheOrRelease(baseDir);
        } catch (RuntimeException neverIntoStartUp) {
            DebugLogger.getInstance().error("UpdateCheck", "The update notice failed", neverIntoStartUp);
        }
    }

    private void noticeFromCacheOrRelease(Path baseDir) {
        UpdateNoticeCache        cache  = new UpdateNoticeCache(baseDir);
        UpdateNoticeCache.Cached cached = cache.read();
        if (cached != null && cached.checkedAt().isAfter(clock.instant().minus(NOTICE_CACHE_TTL))) {
            announceIfNewer(cached.toRelease(), cached::tag);
            return;
        }
        Release release = releases.latest().release();
        if (release == null) {
            return; // Quiet: the network owes this run nothing.
        }
        cache.write(release, clock.instant());
        announceIfNewer(release, release::tag);
    }

    private static void announceIfNewer(Release release, Supplier<String> tag) {
        BuildInfo local = BuildInfo.current();
        if (release == null || !release.isNewerThan(local.commit(), local.time())) {
            return;
        }
        StringBuilder notice = new StringBuilder("A newer build is available: ").append(tag.get())
                .append(" (build ").append(release.commitShort())
                .append(", published ").append(release.publishedAt()).append(")");
        if (release.htmlUrl() != null) {
            notice.append(" -- ").append(release.htmlUrl());
        }
        notice.append(". Run ").append(CommandUsage.render("update")).append(" to install it.");
        OutputFormatter.printInfo(notice.toString());
    }
}
