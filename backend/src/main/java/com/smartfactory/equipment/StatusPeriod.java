/*
 * Responsibility: a stretch of time a machine spent in one status.
 */
package com.smartfactory.equipment;

import java.time.Instant;

/** {@code endedAt} is null while the status is still current. */
public record StatusPeriod(String status, Instant startedAt, Instant endedAt) {
}
