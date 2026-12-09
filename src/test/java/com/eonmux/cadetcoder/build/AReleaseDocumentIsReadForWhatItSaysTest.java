package com.eonmux.cadetcoder.build;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestClock;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the release document has to say before it is believed, and what a check keeps for next
 * time.
 *
 * <p><b>The defect</b>: the only source for "is there a newer build" is a JSON document the origin
 * repository answers with, and documents get thinner than promised -- a release with no jar asset,
 * a draft, or a truncated cache must end the question at "cannot tell" rather than at a download
 * address that points at nothing.</p>
 */
public class AReleaseDocumentIsReadForWhatItSaysTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    /**
     * When the build under test was made; a release is newer or older than the build by when it
     * was published against this, not against the moment the test happens to run.
     */
    private static final Instant BUILT = BuildInfo.current().time();

    private final TestClock clock = TestClock.standing();

    private UpdateNoticeCache cache;

    @Before
    public void setUp() {
        cache = new UpdateNoticeCache(tempFolder.getRoot().toPath());
    }

    /** A check that reads the cache, and fails the test if the cache sends it to the network. */
    private UpdateCheck noticeWithNoNetwork() {
        return new UpdateCheck(() -> {
            throw new AssertionError("a fresh cache was enough; the check asked the network");
        }, clock);
    }

    private static Release parsed(String json) throws Exception {
        return ReleaseLookup.parse(MAPPER.readTree(json));
    }

    @Test
    public void aReleaseDocumentWithAJarAssetIsReadAsARelease() throws Exception {
        Release release = parsed("""
                {"tag_name":"v1.1","html_url":"https://github.com/akumaburn/CadetCoder/releases/tag/v1.1",
                 "target_commitish":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                 "published_at":"2026-11-14T08:00:00Z","draft":false,"prerelease":false,
                 "assets":[
                   {"name":"cadet-latest.jar",
                    "browser_download_url":"https://example.com/cadet-latest.jar"},
                   {"name":"cadet-latest.jar.sha256",
                    "browser_download_url":"https://example.com/cadet-latest.jar.sha256"}]}""");

        assertThat(release).isNotNull();
        assertThat(release.tag()).isEqualTo("v1.1");
        assertThat(release.commit()).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(release.publishedAt()).isEqualTo(Instant.parse("2026-11-14T08:00:00Z"));
        assertThat(release.htmlUrl())
                .isEqualTo("https://github.com/akumaburn/CadetCoder/releases/tag/v1.1");
        assertThat(release.jarUrl()).isEqualTo("https://example.com/cadet-latest.jar");
        assertThat(release.sha256Url()).isEqualTo("https://example.com/cadet-latest.jar.sha256");
        assertThat(release.commitShort()).isEqualTo("aaaaaaa");
    }

    @Test
    public void aReleaseWithoutAJarAssetIsNotAReleaseThisFeatureCanInstall() throws Exception {
        assertThat(parsed("""
                {"tag_name":"v1.1","target_commitish":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                 "published_at":"2026-11-14T08:00:00Z","draft":false,
                 "assets":[{"name":"sources.zip","browser_download_url":"https://example.com/s.zip"}]}"""
        )).isNull();
    }

    @Test
    public void aDraftIsLeftAlone() throws Exception {
        assertThat(parsed("""
                {"tag_name":"v1.1","target_commitish":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                 "published_at":"2026-11-14T08:00:00Z","draft":true,
                 "assets":[{"name":"cadet-latest.jar",
                            "browser_download_url":"https://example.com/cadet-latest.jar"}]}"""
        )).isNull();
    }

    @Test
    public void aDocumentThatIsNotAResponseIsNotARelease() throws Exception {
        assertThat(parsed("{\"message\":\"Not Found\"}")).isNull();
        assertThat(parsed("[]")).isNull();
    }

    @Test
    public void anAnswerWithoutAPublishedTimeCannotBeCompared() throws Exception {
        Release release = parsed("""
                {"tag_name":"v1.1","target_commitish":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                 "assets":[{"name":"cadet-latest.jar",
                            "browser_download_url":"https://example.com/cadet-latest.jar"}]}""");

        assertThat(release).isNotNull();
        assertThat(release.canBeCompared()).isFalse();
    }

    /**
     * The one line a start-up says when the cache holds a newer release: what it is, and where on
     * the repository it lives.
     *
     * <p>The cache is fresh, so this says nothing to the network -- the point is what the notice
     * carries when the network already answered yesterday, which is the shape it has on the
     * overwhelming majority of starts.</p>
     */
    @Test
    public void theStartUpNoticeNamesTheReleaseAndPointsAtItsPage() {
        cache.write(new Release("v1.1", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                                           BUILT.plus(Duration.ofHours(1)),
                                           "https://github.com/akumaburn/CadetCoder/releases/tag/v1.1",
                                           "https://example.com/cadet-latest.jar", null),
                    clock.instant());

        TestOutputCapture output = new TestOutputCapture();
        try {
            noticeWithNoNetwork().printNotice(tempFolder.getRoot().toPath());
            assertThat(output.getAllOutput())
                    .contains("A newer build is available")
                    .contains("v1.1")
                    .contains("https://github.com/akumaburn/CadetCoder/releases/tag/v1.1")
                    .contains("update");
        } finally {
            output.restore();
        }
    }

    /**
     * A current cache is not news. The notice exists for the morning the release is ahead of the
     * build, and the same morning it is behind it says nothing at all.
     */
    @Test
    public void aCacheOfAReleaseThisBuildAlreadyContainsSaysNothing() {
        cache.write(new Release("v0.9", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                                           BUILT.minus(Duration.ofHours(1)),
                                           "https://github.com/akumaburn/CadetCoder/releases/tag/v0.9",
                                           "https://example.com/cadet-latest.jar", null),
                    clock.instant());

        TestOutputCapture output = new TestOutputCapture();
        try {
            noticeWithNoNetwork().printNotice(tempFolder.getRoot().toPath());
            assertThat(output.getAllOutput()).doesNotContain("newer build is available");
        } finally {
            output.restore();
        }
    }

    /* ------------------------------------------------------------------ *
     * What a check keeps for the next start-up                            *
     * ------------------------------------------------------------------ */

    @Test
    public void aCheckKeepsItsAnswerAndTheNextOneReadsItBack() throws Exception {
        assertThat(cache.read()).as("no answer is kept yet").isNull();

        Release release = new Release("v1.1", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                                      Instant.parse("2026-11-14T08:00:00Z"),
                                      "https://github.com/akumaburn/CadetCoder/releases/tag/v1.1",
                                      "https://example.com/cadet-latest.jar",
                                      "https://example.com/cadet-latest.jar.sha256");
        cache.write(release, clock.instant());

        UpdateNoticeCache.Cached cached = cache.read();
        assertThat(cached).isNotNull();
        assertThat(cached.tag()).isEqualTo("v1.1");
        assertThat(cached.commit()).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(cached.publishedAt()).isEqualTo(Instant.parse("2026-11-14T08:00:00Z"));
        assertThat(cached.jarUrl()).isEqualTo("https://example.com/cadet-latest.jar");
        assertThat(cached.checkedAt()).isEqualTo(clock.instant());
        assertThat(cached.htmlUrl())
                .isEqualTo("https://github.com/akumaburn/CadetCoder/releases/tag/v1.1");

        Release readBack = cached.toRelease();
        assertThat(readBack).isNotNull();
        assertThat(readBack.isNewerThan("7140268", Instant.parse("2026-11-14T07:00:00Z"))).isTrue();

        // A half-written or foreign document is no answer, and no answer only means asking again.
        Path cacheFile = tempFolder.getRoot().toPath().resolve("update-check.json");
        Files.writeString(cacheFile, "{ truncated");
        assertThat(cache.read()).isNull();
    }
}
