/*
 * Responsibility: the data-service's answer: rows that are valid on their own, and rows that are not.
 */
package com.smartfactory.imports;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record CleanedFile(int totalRows, List<Row> accepted, List<Rejection> rejected) {

    /** {@code values} are normalised (times in UTC); {@code raw} is what the file said. */
    public record Row(int rowNumber, Map<String, String> values, Map<String, String> raw) {

        public String text(String column) {
            return values.get(column);
        }

        public Instant time(String column) {
            return Instant.parse(values.get(column));
        }

        public int integer(String column) {
            return Integer.parseInt(values.get(column));
        }

        public BigDecimal decimal(String column) {
            return new BigDecimal(values.get(column));
        }

        public Rejection reject(String reason, String message) {
            return new Rejection(rowNumber, reason, message, raw);
        }
    }

    public record Rejection(int rowNumber, String reason, String message, Map<String, String> raw) {
    }
}
