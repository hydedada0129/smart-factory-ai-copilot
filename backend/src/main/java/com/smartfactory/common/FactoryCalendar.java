/*
 * Responsibility: the factory reporting day. Turns the dates a user picks into exact moments, using the
 * factory time zone (Asia/Taipei by default), and refuses ranges that are reversed, absurd or too long.
 */
package com.smartfactory.common;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.smartfactory.common.error.ApiException;

@Component
public class FactoryCalendar {

    public static final int DEFAULT_DAYS = 30;
    public static final int MAX_DAYS = 92;
    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(2100, 1, 1);

    /** Whole factory days: {@code from} and {@code to} are both included; {@code end} itself is not. */
    public record Period(LocalDate from, LocalDate to, Instant start, Instant end) {

        /** For SQL parameters: the PostgreSQL driver accepts OffsetDateTime but not Instant. */
        public OffsetDateTime sqlStart() {
            return start.atOffset(ZoneOffset.UTC);
        }

        public OffsetDateTime sqlEnd() {
            return end.atOffset(ZoneOffset.UTC);
        }
    }

    private final ZoneId zone;
    private final Clock clock;

    public FactoryCalendar(@Value("${smartfactory.time-zone}") ZoneId zone, Clock clock) {
        this.zone = zone;
        this.clock = clock;
    }

    public ZoneId zone() {
        return zone;
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(zone));
    }

    /** Missing dates default to the 30 days ending at {@code to}, and {@code to} defaults to today. */
    public Period period(LocalDate from, LocalDate to) {
        requireSane(from);
        requireSane(to);
        LocalDate last = to != null ? to : from != null && from.isAfter(today()) ? from : today();
        LocalDate first = from != null ? from : last.minusDays(DEFAULT_DAYS - 1L);
        if (first.isAfter(last)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE",
                    "from (" + first + ") must not be after to (" + last + ")");
        }
        if (ChronoUnit.DAYS.between(first, last) >= MAX_DAYS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DATE_RANGE_TOO_LONG",
                    "The range may cover at most " + MAX_DAYS + " days");
        }
        return new Period(first, last, startOf(first), startOf(last.plusDays(1)));
    }

    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(zone).toInstant();
    }

    private static void requireSane(LocalDate date) {
        if (date != null && (date.isBefore(EARLIEST) || date.isAfter(LATEST))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE",
                    "Dates must be between " + EARLIEST + " and " + LATEST);
        }
    }
}
