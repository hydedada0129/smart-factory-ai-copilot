/*
 * Responsibility: one machine with its alarm limits and current status, as the API returns it.
 */
package com.smartfactory.equipment;

import java.math.BigDecimal;
import java.time.Instant;

/** {@code status} and {@code statusSince} are null for a machine that has never reported a status. */
public record Equipment(long id, String code, String name, String type, String location,
                        BigDecimal temperatureMax, BigDecimal vibrationMax, String status, Instant statusSince) {
}
