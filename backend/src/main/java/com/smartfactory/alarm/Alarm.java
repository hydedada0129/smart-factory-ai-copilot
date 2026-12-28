/*
 * Responsibility: one alarm as the API returns it, including who handled it and when.
 */
package com.smartfactory.alarm;

import java.time.Instant;

/** {@code conditionEndedAt} is null while the machine still reports the problem. */
public record Alarm(long id, long equipmentId, String equipmentCode, String code, String name, Severity severity,
                    AlarmStatus status, Instant raisedAt, Instant conditionEndedAt, Instant acknowledgedAt,
                    String acknowledgedBy, Instant clearedAt, String clearedBy, String note) {
}
