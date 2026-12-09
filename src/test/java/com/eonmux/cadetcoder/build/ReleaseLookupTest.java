package com.eonmux.cadetcoder.build;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reading the moments a release document and the notice cache write.
 *
 * <p>Locks that a well-formed instant is read, surrounding blanks included, and that an absent or
 * malformed one is absent rather than a failure. Release documents themselves are covered by
 * {@link AReleaseDocumentIsReadForWhatItSaysTest}.</p>
 */
class ReleaseLookupTest {

    @Test
    void anIsoInstantIsRead() {
        Instant read = ReleaseLookup.instant(" 2026-03-01T12:00:00Z ");

        assertThat(read).isEqualTo(Instant.parse("2026-03-01T12:00:00Z"));
    }

    @Test
    void anAbsentOrMalformedInstantIsAbsent() {
        assertThat(ReleaseLookup.instant(null)).isNull();
        assertThat(ReleaseLookup.instant("   ")).isNull();
        assertThat(ReleaseLookup.instant("last Tuesday")).isNull();
    }
}
