/* Responsibility: the answer to one question, as sent to the page. */
package com.smartfactory.ai;

public record AiAnswer(long id, Status status, String title, String message, String sql, Chart chart, QueryResult result) {

    public enum Status { ANSWERED, CANNOT_ANSWER }

    public enum ChartType { BAR, LINE }

    /** {@code label} and {@code value} are positions in the result's columns. Null instead of a chart: show the table only. */
    public record Chart(ChartType type, int label, int value) {
    }

    static AiAnswer cannotAnswer(long id, String message) {
        return new AiAnswer(id, Status.CANNOT_ANSWER, null, message, null, null, null);
    }
}
