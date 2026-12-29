/*
 * Responsibility: a lot's path through the factory: each machine it ran on, and the alarms on that machine
 * during the run.
 */
package com.smartfactory.lot;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.smartfactory.alarm.Severity;

public record LotTrace(Lot lot, List<Run> runs) {

    public record Run(int stepNo, long equipmentId, String equipmentCode, String equipmentName, Instant startedAt,
                      Instant endedAt, int unitsTotal, int unitsPassed, BigDecimal yieldPercent,
                      List<RunAlarm> alarms) {
    }

    /** {@code conditionEndedAt} is null while the machine still reports the problem. */
    public record RunAlarm(long id, String code, String name, Severity severity, Instant raisedAt,
                           Instant conditionEndedAt) {
    }
}
