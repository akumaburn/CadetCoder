package com.eonmux.cadetcoder.build;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * What a check concludes from what the origin repository answered, and when the start-up notice
 * asks again rather than reading the answer it kept.
 *
 * <p>The repository is a stand-in: what GitHub publishes on the day the suite runs is not what any
 * of this is about, and a check that reached it would make the suite depend on the network.</p>
 */
class AnUpdateCheckSaysWhatTheReleasesSayTest {

    /** When the build under test was made; a release is newer than it by being published after. */
    private static final Instant BUILT = BuildInfo.current().time();

    private static final String THIS_COMMIT = BuildInfo.current().commit();

    private static final String OTHER_COMMIT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private final TestClock clock = TestClock.standing();

    @TempDir
    Path baseDir;

    private TestOutputCapture output;

    @BeforeEach
    void capture() {
        output = new TestOutputCapture();
    }

    @AfterEach
    void restore() {
        output.restore();
    }

    private static Release published(String commit, Instant when) {
        return new Release("v9.9", commit, when,
                           "https://github.com/akumaburn/CadetCoder/releases/tag/v9.9",
                           "https://example.com/cadet-latest.jar", null);
    }

    /** A repository whose latest release is {@code release}, counting how often it is asked. */
    private static final class Releasing implements ReleaseSource {
        private final Release       release;
        private final AtomicInteger asked = new AtomicInteger();

        private Releasing(Release release) {
            this.release = release;
        }

        @Override
        public Answer latest() {
            asked.incrementAndGet();
            return Answer.of(release);
        }
    }

    @Test
    void aReleaseOfOtherWorkPublishedAfterThisBuildIsNewer() {
        UpdateCheck.Result result = new UpdateCheck(
                () -> ReleaseSource.Answer.of(published(OTHER_COMMIT, BUILT.plus(Duration.ofDays(1)))),
                clock).checkNow();

        assertThat(result.state()).isEqualTo(UpdateCheck.State.NEWER_AVAILABLE);
        assertThat(result.release().tag()).isEqualTo("v9.9");
    }

    @Test
    void theReleaseThisBuildCameFromIsUpToDate() {
        UpdateCheck.Result result = new UpdateCheck(
                () -> ReleaseSource.Answer.of(published(THIS_COMMIT, BUILT.plus(Duration.ofDays(1)))),
                clock).checkNow();

        assertThat(result.state()).isEqualTo(UpdateCheck.State.UP_TO_DATE);
    }

    @Test
    void aRefusalIsReportedInItsOwnWordsRatherThanAsTheNetworkBeingDown() {
        UpdateCheck.Result result = new UpdateCheck(
                () -> new ReleaseSource.Answer(null, "the API refused the lookup"), clock).checkNow();

        assertThat(result.state()).isEqualTo(UpdateCheck.State.UNKNOWN);
        assertThat(result.reason()).isEqualTo("the API refused the lookup");
    }

    @Test
    void noReleaseReachedSaysTheNetworkMayBeDown() {
        UpdateCheck.Result result = new UpdateCheck(ReleaseSource.Answer::none, clock).checkNow();

        assertThat(result.state()).isEqualTo(UpdateCheck.State.UNKNOWN);
        assertThat(result.reason()).contains("no release could be reached")
                                   .contains("the network may be down");
    }

    /** The notice is optional: a defect in it must not stop the command the user asked for. */
    @Test
    void aNoticeThatFailsSaysNothingAndLetsTheRunGoOn() {
        UpdateCheck check = new UpdateCheck(() -> {
            throw new IllegalStateException("a release source with a defect");
        }, clock);

        assertThatCode(() -> check.printNotice(baseDir)).doesNotThrowAnyException();
        assertThat(output.getAllOutput()).doesNotContain("a release source with a defect");
    }

    @Test
    void theNoticeAsksOnceAndReadsItsOwnAnswerForADay() {
        Releasing   releases = new Releasing(published(OTHER_COMMIT, BUILT.plus(Duration.ofDays(1))));
        UpdateCheck check    = new UpdateCheck(releases, clock);

        check.printNotice(baseDir);
        clock.advance(Duration.ofHours(23));
        check.printNotice(baseDir);

        assertThat(releases.asked).as("the second start-up read the answer the first one kept")
                                  .hasValue(1);
        assertThat(output.getAllOutput()).contains("A newer build is available: v9.9");
    }

    @Test
    void anAnswerOlderThanADayIsAskedAgain() {
        Releasing   releases = new Releasing(published(OTHER_COMMIT, BUILT.plus(Duration.ofDays(1))));
        UpdateCheck check    = new UpdateCheck(releases, clock);

        check.printNotice(baseDir);
        clock.advance(Duration.ofHours(25));
        check.printNotice(baseDir);

        assertThat(releases.asked).hasValue(2);
        assertThat(new UpdateNoticeCache(baseDir).read().checkedAt())
                .as("the answer kept is stamped with when it was asked")
                .isEqualTo(clock.instant());
    }

    @Test
    void aStartUpThatReachesNoReleaseSaysNothingAndKeepsNothing() {
        new UpdateCheck(ReleaseSource.Answer::none, clock).printNotice(baseDir);

        assertThat(output.getAllOutput()).doesNotContain("newer build");
        assertThat(new UpdateNoticeCache(baseDir).read()).isNull();
    }
}
