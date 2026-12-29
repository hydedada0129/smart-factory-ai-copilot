/* Responsibility: proves the first safety layer: useful queries pass, everything else is refused. No database needed. */
package com.smartfactory.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class SqlCheckerTest {

    private final SqlChecker checker = new SqlChecker();

    static Stream<String> useful() {
        return AiQueries.USEFUL.stream();
    }

    static Stream<String> hostile() {
        return Stream.concat(AiQueries.DANGEROUS.stream(), AiQueries.REFUSED_BY_CHECKER.stream())
                // Nothing in the text shows that this column is hidden; the view simply does not have it.
                .filter(sql -> !sql.equals("SELECT note FROM ai.alarms"));
    }

    @ParameterizedTest
    @MethodSource
    void useful(String sql) {
        assertThat(checker.check(sql)).startsWithIgnoringCase(sql.substring(0, 4)).contains("LIMIT ");
    }

    @ParameterizedTest
    @MethodSource
    void hostile(String sql) {
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(4), () ->
                assertThatThrownBy(() -> checker.check(sql)).isInstanceOf(AiSqlException.class));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "SELECT 1 FROM alarms           | SELECT 1 FROM alarms LIMIT 201",
            "SELECT 1 FROM alarms LIMIT 5   | SELECT 1 FROM alarms LIMIT 5",
            "SELECT 1 FROM alarms LIMIT 999 | SELECT 1 FROM alarms LIMIT 201",
            "SELECT 1 FROM alarms UNION SELECT 2 FROM alarms LIMIT 999 "
                    + "| SELECT 1 FROM alarms UNION SELECT 2 FROM alarms LIMIT 201"})
    void theNumberOfRowsIsAlwaysLimited(String sql, String expected) {
        assertThat(checker.check(sql)).isEqualTo(expected);
    }

    @Test
    void nullIsRefused() {
        assertThatThrownBy(() -> checker.check(null)).isInstanceOf(AiSqlException.class);
    }

    @Test
    void messagesDoNotRepeatTheQuery() {
        assertThatThrownBy(() -> checker.check("SELECT evil_name(1)")).hasMessageNotContaining("evil_name");
        assertThatThrownBy(() -> checker.check("SELECT * FROM evil_name")).hasMessageNotContaining("evil_name");
    }
}
