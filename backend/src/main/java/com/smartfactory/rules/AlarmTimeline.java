/*
 * Responsibility: decides where a raised or ended alarm fits among the alarms already recorded for the
 * same machine and alarm code, including events that arrive late. See docs/data-rules.md.
 */
package com.smartfactory.rules;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public record AlarmTimeline(List<Period> periods) {

    /** One alarm; {@code endedAt} is null while its condition is still present. */
    public record Period(long alarmId, Instant raisedAt, Instant endedAt) {

        private boolean overlaps(Instant from, Instant to) {
            boolean startsBeforeOtherEnds = to == null || raisedAt.isBefore(to);
            boolean endsAfterOtherStarts = endedAt == null || endedAt.isAfter(from);
            return startsBeforeOtherEnds && endsAfterOtherStarts;
        }
    }

    /**
     * True if an alarm covering raisedAt..endedAt overlaps no recorded one. Raising again at the exact
     * moment the previous alarm ended is allowed.
     *
     * @param endedAt the matching end if it is already known (same file), otherwise null
     */
    public boolean canRaise(Instant raisedAt, Instant endedAt) {
        return periods.stream().noneMatch(p -> p.raisedAt().equals(raisedAt) || p.overlaps(raisedAt, endedAt));
    }

    /** The alarm this end event belongs to: still active, and raised no later than the end. */
    public Optional<Period> activeAt(Instant endedAt) {
        return periods.stream()
                .filter(p -> p.endedAt() == null && !p.raisedAt().isAfter(endedAt))
                .max(Comparator.comparing(Period::raisedAt));
    }
}
