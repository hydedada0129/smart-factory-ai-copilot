/*
 * Responsibility: a reporting day starts at midnight in Taipei, and unusable date ranges are refused.
 */
package com.smartfactory.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.smartfactory.common.FactoryCalendar.Period;
import com.smartfactory.common.error.ApiException;

class FactoryCalendarTest {

    /** 16:30 UTC on the 5th is already 00:30 on the 6th in Taipei. */
    private final FactoryCalendar calendar = new FactoryCalendar(ZoneId.of("Asia/Taipei"),
            Clock.fixed(Instant.parse("2026-01-05T16:30:00Z"), ZoneOffset.UTC));

    @Test
    void aDayRunsFromMidnightToMidnightInTaipei() {
        LocalDate day = LocalDate.of(2026, 1, 5);
        Period period = calendar.period(day, day);
        assertThat(period.start()).isEqualTo("2026-01-04T16:00:00Z");
        assertThat(period.end()).isEqualTo("2026-01-05T16:00:00Z");
    }

    @Test
    void todayIsTheFactorysDateNotTheServers() {
        assertThat(calendar.today()).isEqualTo("2026-01-06");
    }

    @Test
    void defaultsToTheThirtyDaysEndingToday() {
        Period period = calendar.period(null, null);
        assertThat(period.from()).isEqualTo("2025-12-08");
        assertThat(period.to()).isEqualTo("2026-01-06");
    }

    @Test
    void aFutureStartAloneMeansThatDay() {
        Period period = calendar.period(LocalDate.of(2026, 2, 1), null);
        assertThat(period.to()).isEqualTo("2026-02-01");
    }

    @Test
    void refusesUnusableRanges() {
        LocalDate day = LocalDate.of(2026, 1, 5);
        assertRefused(day, day.minusDays(1), "INVALID_DATE_RANGE");
        assertThat(calendar.period(day.minusDays(91), day)).isNotNull();
        assertRefused(day.minusDays(92), day, "DATE_RANGE_TOO_LONG");
        assertRefused(LocalDate.MIN, null, "INVALID_DATE");
        assertRefused(null, LocalDate.MAX, "INVALID_DATE");
    }

    private void assertRefused(LocalDate from, LocalDate to, String code) {
        assertThatThrownBy(() -> calendar.period(from, to)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }
}
