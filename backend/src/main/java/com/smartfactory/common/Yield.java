/*
 * Responsibility: the one yield formula: units passed / units total, in percent. Always computed from
 * summed units, never by averaging percentages, so a small run cannot outweigh a large one.
 */
package com.smartfactory.common;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class Yield {

    private Yield() {
    }

    /** Two decimals; null when nothing was produced, which is not the same as 0 %. */
    public static BigDecimal percent(long unitsPassed, long unitsTotal) {
        return unitsTotal == 0 ? null
                : BigDecimal.valueOf(unitsPassed * 100).divide(BigDecimal.valueOf(unitsTotal), 2, RoundingMode.HALF_UP);
    }
}
