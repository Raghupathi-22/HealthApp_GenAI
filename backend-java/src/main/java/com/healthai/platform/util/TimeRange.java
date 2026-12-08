package com.healthai.platform.util;

import com.healthai.platform.exception.BadRequestException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * Immutable instant range parsed from lenient {@code from}/{@code to} query parameters. Accepts ISO dates
 * ({@code 2025-01-31}: from = start of day, to = end of day, UTC), ISO instants or local date-times (UTC).
 */
public record TimeRange(Instant from, Instant to) {

    public static TimeRange parse(String from, String to, int defaultDays, Clock clock) {
        Instant end = to == null || to.isBlank() ? clock.instant() : parseBoundary(to, true);
        Instant start = from == null || from.isBlank() ? end.minus(defaultDays, ChronoUnit.DAYS) : parseBoundary(from, false);
        if (start.isAfter(end)) {
            throw new BadRequestException("'from' must be before 'to'");
        }
        return new TimeRange(start, end);
    }

    static Instant parseBoundary(String value, boolean endOfDay) {
        String v = value.trim();
        try {
            LocalDate date = LocalDate.parse(v);
            return endOfDay
                    ? date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusNanos(1)
                    : date.atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException ignored) {
            // not a plain date
        }
        try {
            return Instant.parse(v);
        } catch (DateTimeParseException ignored) {
            // not an instant
        }
        try {
            return OffsetDateTime.parse(v).toInstant();
        } catch (DateTimeParseException ignored) {
            // not an offset date-time
        }
        try {
            return LocalDateTime.parse(v).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ex) {
            throw new BadRequestException("Invalid date/time '" + value + "'. Use yyyy-MM-dd or ISO-8601 date-time.");
        }
    }
}
