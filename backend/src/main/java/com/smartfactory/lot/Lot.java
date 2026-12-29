/*
 * Responsibility: one production lot with totals over all its runs.
 */
package com.smartfactory.lot;

import java.math.BigDecimal;
import java.time.Instant;

public record Lot(long id, String code, String productCode, String productName, int quantity, int runs,
                  Instant startedAt, Instant endedAt, BigDecimal yieldPercent) {
}
