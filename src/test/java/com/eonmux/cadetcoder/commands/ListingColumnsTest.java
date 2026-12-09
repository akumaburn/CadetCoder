package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** The columns of a long listing: size, age and permissions. */
class ListingColumnsTest {

    /** The time every age here is counted to. */
    private static final TestClock CLOCK = TestClock.standing();

    @TempDir
    Path directory;

    private static FileTime ago(Duration age) {
        return FileTime.from(CLOCK.instant().minus(age));
    }

    @Test
    void aSizeIsWrittenInTheLargestUnitThatKeepsItAtOneOrMore() {
        assertThat(ListingColumns.size(512)).isEqualTo("512B");
        assertThat(ListingColumns.size(1536)).isEqualTo(String.format("%.1fK", 1.5));
        assertThat(ListingColumns.size(5L * 1024 * 1024)).isEqualTo(String.format("%.1fM", 5.0));
    }

    @Test
    void anExabyteScaleSizeStaysWithinTheUnitLetters() {
        assertThat(ListingColumns.size(Long.MAX_VALUE)).endsWith("E");
    }

    @Test
    void aRecentAgeIsRightAlignedInItsColumn() {
        assertThat(ListingColumns.age(ago(Duration.ofSeconds(5)), CLOCK)).isEqualTo("    just now");
        assertThat(ListingColumns.age(ago(Duration.ofMinutes(1).plusSeconds(5)), CLOCK)).isEqualTo("   1 min ago");
        assertThat(ListingColumns.age(ago(Duration.ofHours(3).plusSeconds(5)), CLOCK)).isEqualTo("   3 hrs ago");
        assertThat(ListingColumns.age(ago(Duration.ofDays(2).plusSeconds(5)), CLOCK)).isEqualTo("  2 days ago");
    }

    @Test
    void aTimeInTheFutureIsSaidToBeOne() {
        assertThat(ListingColumns.age(FileTime.from(CLOCK.instant().plus(Duration.ofHours(1))), CLOCK))
                .isEqualTo(" future date");
    }

    @Test
    void anAgeOfAWeekOrMoreIsADate() {
        assertThat(ListingColumns.age(ago(Duration.ofDays(30)), CLOCK)).matches("\\S+ \\d{2} \\d{2}:\\d{2}");
    }

    @Test
    void permissionsAreNineCharactersAndAReadableFileReadsAsSuch() throws IOException {
        Path file = Files.writeString(directory.resolve("a.txt"), "x");

        String permissions = ListingColumns.permissions(file);

        assertThat(permissions).hasSize(9).startsWith("r");
        assertThat(ListingColumns.permissions(directory.resolve("missing"))).isEqualTo("---------");
    }
}
