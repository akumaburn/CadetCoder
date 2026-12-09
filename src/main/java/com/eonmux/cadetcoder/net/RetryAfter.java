package com.eonmux.cadetcoder.net;

import java.net.http.HttpHeaders;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * How long a provider that answered 429 asked to be left alone, read from its response headers.
 *
 * <p>{@code Retry-After-Ms}, which OpenAI and Anthropic send and which carries sub-second
 * precision, is taken before {@code Retry-After} in both forms RFC 7231 defines: a delay in
 * seconds and an HTTP-date. Taking the millisecond form first matters at the short end: a provider
 * asking for 200ms expressed as {@code Retry-After: 1} rounds up to five times the wait it
 * wanted.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class RetryAfter {

    private RetryAfter() {
    }

    /**
     * Reads the provider's retry hint.
     *
     * @param headers the response headers, may be null
     * @param now     when the response arrived, which a hint naming a date is a wait from
     * @return the hint, or null when absent, malformed, or already in the past
     */
    static Duration from(HttpHeaders headers, Instant now) {
        if (headers == null) {
            return null;
        }
        Optional<Duration> millis = headers.firstValue("Retry-After-Ms")
                                           .map(RetryAfter::positiveMillis);
        if (millis.isPresent()) {
            return millis.get();
        }
        return headers.firstValue("Retry-After")
                      .map(String::trim)
                      .filter(value -> !value.isEmpty())
                      .map(value -> secondsOrDate(value, now))
                      .orElse(null);
    }

    /** A {@code Retry-After-Ms} value, or {@code null} when it is not a positive number. */
    private static Duration positiveMillis(String value) {
        try {
            double parsed = Double.parseDouble(value.trim());
            return parsed > 0 ? Duration.ofMillis((long) Math.ceil(parsed)) : null;
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    /** A {@code Retry-After} value in either of its forms, or {@code null} when it names no wait. */
    private static Duration secondsOrDate(String value, Instant now) {
        try {
            long seconds = Long.parseLong(value);
            return seconds > 0 ? Duration.ofSeconds(seconds) : null;
        } catch (NumberFormatException notSeconds) {
            return untilDate(value, now);
        }
    }

    /** The wait until an HTTP-date, or {@code null} when it is malformed or already past. */
    private static Duration untilDate(String value, Instant now) {
        try {
            ZonedDateTime when = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME);
            Duration delay = Duration.between(now, when.toInstant());
            return delay.isNegative() || delay.isZero() ? null : delay;
        } catch (DateTimeException | ArithmeticException notADate) {
            return null;
        }
    }
}
