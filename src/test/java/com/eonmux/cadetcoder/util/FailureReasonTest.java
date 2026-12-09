package com.eonmux.cadetcoder.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A failure is told to the person by its reason, never by its Java class name. */
class FailureReasonTest {

    @Test
    void aFailureIsToldByItsMessage() {
        assertThat(FailureReason.of(new IllegalStateException("  the index is closed  ")))
                .isEqualTo("the index is closed");
    }

    @Test
    void aFailureWithoutAMessageIsAnInternalErrorAndNotItsType() {
        assertThat(FailureReason.of(new NullPointerException()))
                .isEqualTo(FailureReason.WITHOUT_A_MESSAGE)
                .doesNotContain("NullPointerException");
        assertThat(FailureReason.of(new IllegalArgumentException(" ")))
                .isEqualTo(FailureReason.WITHOUT_A_MESSAGE);
        assertThat(FailureReason.of(null)).isEqualTo(FailureReason.WITHOUT_A_MESSAGE);
    }
}
