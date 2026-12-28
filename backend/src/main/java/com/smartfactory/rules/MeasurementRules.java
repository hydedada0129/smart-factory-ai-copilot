/*
 * Responsibility: decides what happens when a machine already has a measurement for the same time.
 * Stored measurements are never overwritten. See docs/data-rules.md.
 */
package com.smartfactory.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class MeasurementRules {

    /** Matches measurements.temperature_c NUMERIC(6,2) and vibration_mm_s NUMERIC(6,3). */
    private static final int TEMPERATURE_SCALE = 2;
    private static final int VIBRATION_SCALE = 3;

    public record Reading(BigDecimal temperatureC, BigDecimal vibrationMmS) {
    }

    private MeasurementRules() {
    }

    /** {@code stored} is null when there is no measurement for this machine and time. */
    public static RowOutcome classify(Reading stored, Reading incoming) {
        if (stored == null) {
            return RowOutcome.ACCEPT;
        }
        boolean same = sameAt(TEMPERATURE_SCALE, stored.temperatureC(), incoming.temperatureC())
                && sameAt(VIBRATION_SCALE, stored.vibrationMmS(), incoming.vibrationMmS());
        return same ? RowOutcome.DUPLICATE : RowOutcome.CONFLICT;
    }

    /** Compares as the database would store them, so 66.2 equals 66.20. */
    private static boolean sameAt(int scale, BigDecimal a, BigDecimal b) {
        return a.setScale(scale, RoundingMode.HALF_UP).equals(b.setScale(scale, RoundingMode.HALF_UP));
    }
}
