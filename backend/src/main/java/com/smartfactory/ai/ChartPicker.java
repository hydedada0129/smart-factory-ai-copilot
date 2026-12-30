/* Responsibility: accepts the AI's chart suggestion only if it fits the actual result; otherwise there is just the table. */
package com.smartfactory.ai;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import com.smartfactory.ai.AiAnswer.Chart;
import com.smartfactory.ai.AiAnswer.ChartType;

final class ChartPicker {

    private static final int MAX_BARS = 30;

    private ChartPicker() {
    }

    static Chart pick(AiProposal proposal, QueryResult result) {
        int label = position(result, proposal.chartLabel());
        int value = position(result, proposal.chartValue());
        int rows = result.rows().size();
        if (label < 0 || value < 0 || label == value || rows < 2) {
            return null;
        }
        List<Object> labels = result.rows().stream().map(row -> row.get(label)).toList();
        boolean numbers = result.rows().stream().map(row -> row.get(value)).filter(Objects::nonNull)
                .allMatch(Number.class::isInstance)
                && result.rows().stream().anyMatch(row -> row.get(value) != null);
        // One value per label: a chart of several machines over time would mix them up.
        if (!numbers || labels.stream().anyMatch(Objects::isNull) || labels.stream().distinct().count() != rows) {
            return null;
        }
        boolean times = labels.stream().allMatch(l -> l instanceof LocalDate || l instanceof Instant);
        if ("LINE".equals(proposal.chart()) && times) {
            return new Chart(ChartType.LINE, label, value);
        }
        boolean negative = result.rows().stream().anyMatch(row -> row.get(value) instanceof Number n && n.doubleValue() < 0);
        return "BAR".equals(proposal.chart()) && rows <= MAX_BARS && !negative
                ? new Chart(ChartType.BAR, label, value) : null;
    }

    private static int position(QueryResult result, String column) {
        return column == null ? -1 : result.columns().indexOf(column);
    }
}
