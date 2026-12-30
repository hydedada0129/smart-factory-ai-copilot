/* Responsibility: a chart appears only when the result really fits it. */
package com.smartfactory.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import com.smartfactory.ai.AiAnswer.Chart;
import com.smartfactory.ai.AiAnswer.ChartType;

import org.junit.jupiter.api.Test;

class ChartPickerTest {

    private static final LocalDate DAY = LocalDate.of(2026, 1, 1);

    private static Chart pick(String chart, Object... cells) {
        List<List<Object>> rows = IntStream.range(0, cells.length / 2)
                .mapToObj(i -> Arrays.asList(cells[2 * i], cells[2 * i + 1])).toList();
        return ChartPicker.pick(new AiProposal(true, "", "", chart, "k", "v", ""),
                new QueryResult(List.of("k", "v"), rows, false));
    }

    @Test
    void acceptsSuggestionsThatFit() {
        assertThat(pick("BAR", "A", 3L, "B", 1L)).isEqualTo(new Chart(ChartType.BAR, 0, 1));
        assertThat(pick("LINE", DAY, new BigDecimal("1.5"), DAY.plusDays(1), null)).isEqualTo(new Chart(ChartType.LINE, 0, 1));
        assertThat(pick("BAR", DAY, 1L, DAY.plusDays(1), 2L)).isEqualTo(new Chart(ChartType.BAR, 0, 1));
    }

    @Test
    void showsOnlyTheTableOtherwise() {
        assertThat(pick("NONE", "A", 3L, "B", 1L)).isNull();
        assertThat(pick("PIE", "A", 3L, "B", 1L)).isNull();
        assertThat(pick(null, "A", 3L, "B", 1L)).isNull();
        assertThat(pick("BAR", "A", 3L)).isNull();
        assertThat(pick("BAR", "A", "x", "B", "y")).isNull();
        assertThat(pick("BAR", "A", null, "B", null)).isNull();
        assertThat(pick("BAR", "A", -1L, "B", 1L)).isNull();
        assertThat(pick("BAR", null, 1L, "B", 1L)).isNull();
        assertThat(pick("LINE", "A", 3L, "B", 1L)).isNull();
        assertThat(pick("LINE", DAY, 3L, DAY, 1L)).isNull();
        assertThat(ChartPicker.pick(new AiProposal(true, "", "", "BAR", "nope", null, ""),
                new QueryResult(List.of("k"), List.of(List.of("a"), List.of("b")), false))).isNull();
    }
}
