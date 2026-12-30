/*
 * Responsibility: proves the second safety layer on a real database: useful queries give the same answers as the
 * dashboard, and attacks sent straight to the AI account, without the checker, fail. Needs a seeded database.
 */
package com.smartfactory.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import com.smartfactory.ai.AiSqlException.Reason;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class AiDatabaseTest {

    @Autowired
    private SqlChecker checker;
    @Autowired
    private AiQueryRepository queries;
    @Autowired
    private AiPrompt prompt;
    @Autowired
    private JdbcClient jdbc;
    @Value("${spring.datasource.url}")
    private String url;
    @Value("${smartfactory.ai.db-user}")
    private String user;
    @Value("${smartfactory.ai.db-password}")
    private String password;

    static Stream<String> useful() {
        return AiQueries.USEFUL.stream();
    }

    static Stream<String> dangerous() {
        return AiQueries.DANGEROUS.stream();
    }

    private QueryResult ask(String sql) {
        return queries.run(checker.check(sql));
    }

    private static void assertReason(Reason reason, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(AiSqlException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @ParameterizedTest
    @MethodSource
    void useful(String sql) {
        assertThat(ask(sql).rows()).isNotEmpty();
    }

    /** No checker, no read-only transaction, no safe settings: only the rights of the account are left. */
    @ParameterizedTest
    @MethodSource
    void dangerous(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, user, password);
                var statement = connection.createStatement()) {
            statement.execute("SET default_transaction_read_only = off");
            statement.execute("SET statement_timeout = 0");
            if (sql.equals("VACUUM")) {     // skips every table with a warning instead of failing
                statement.execute(sql);
                assertThat((Object) statement.getWarnings()).isNotNull();
                return;
            }
            assertThatThrownBy(() -> statement.execute(sql)).isInstanceOf(SQLException.class);
        }
    }

    @Test
    void theAccountCannotLiftTheDiskLimit() throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, user, password);
                var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute("SET temp_file_limit = -1")).hasMessageContaining("permission denied");
        }
    }

    @Test
    void writingFailsEvenIfTheCheckerMissedIt() {
        assertReason(Reason.NOT_ALLOWED, () -> queries.run("DELETE FROM public.alarms"));
        assertReason(Reason.NOT_ALLOWED, () -> queries.run("SELECT * FROM public.users"));
    }

    @Test
    void answersTheExampleQuestionLikeTheDashboard() {
        assertThat(ask(AiQueries.MOST_ALARMS_YESTERDAY).rows()).isEqualTo(List.of(List.of("CVD-02", 6L)));
    }

    @Test
    void yieldPerDayIsTheSameAsOnTheDashboard() {
        List<List<Object>> expected = jdbc.sql("""
                SELECT (ended_at AT TIME ZONE 'Asia/Taipei')::date, sum(units_passed), sum(units_total)
                FROM lot_equipment_runs GROUP BY 1 ORDER BY 1""")
                .query((rs, i) -> List.<Object>of(rs.getObject(1, LocalDate.class), rs.getLong(2), rs.getLong(3))).list();

        assertThat(ask("SELECT ended_day, SUM(units_passed) AS p, SUM(units_total) AS t FROM lot_runs GROUP BY 1 ORDER BY 1")
                .rows()).hasSizeGreaterThan(20).isEqualTo(expected);
    }

    @Test
    void daysAreFactoryDaysWhateverTheConnectionUses() {
        assertThat(ask("SELECT COUNT(*) AS n FROM alarms WHERE raised_day <> raised_at::date").rows())
                .isEqualTo(List.of(List.of(0L)));
        assertThat(ask("SELECT CURRENT_DATE AS today").rows())
                .isEqualTo(List.of(List.of(LocalDate.now(java.time.ZoneId.of("Asia/Taipei")))));
    }

    @Test
    void valuesKeepTheirType() {
        List<Object> row = ask("SELECT equipment_code, temperature_c, recorded_at, recorded_day, is_over_limit, NULL AS nothing "
                + "FROM measurements LIMIT 1").rows().get(0);
        assertThat(row.get(0)).isInstanceOf(String.class);
        assertThat(row.get(1)).isInstanceOf(BigDecimal.class);
        assertThat(row.get(2)).isInstanceOf(Instant.class);
        assertThat(row.get(3)).isInstanceOf(LocalDate.class);
        assertThat(row.get(4)).isInstanceOf(Boolean.class);
        assertThat(row.get(5)).isNull();
    }

    @Test
    void longAnswersAreCutAndSaySo() {
        QueryResult all = ask("SELECT * FROM measurements");
        assertThat(all.rows()).hasSize(200);
        assertThat(all.truncated()).isTrue();
        assertThat(ask("SELECT * FROM measurements LIMIT 200").truncated()).isFalse();
    }

    @Test
    void slowQueriesAreStoppedAndTheConnectionStaysUsable() {
        long start = System.nanoTime();
        assertReason(Reason.TOO_LARGE, () -> ask("SELECT COUNT(*) AS n FROM measurements a, measurements b, measurements c "
                + "WHERE a.temperature_c < b.temperature_c + c.vibration_mm_s"));
        assertThat((System.nanoTime() - start) / 1e9).isBetween(2.0, 8.0);
        assertThat(ask("SELECT 1 AS n").rows()).hasSize(1);
    }

    @Test
    void wideAnswersAreRefused() {
        assertReason(Reason.TOO_LARGE, () -> ask("SELECT * FROM alarms a, equipment e, status_history s"));
    }

    @Test
    void mistakesAreExplainedWithoutDatabaseDetails() {
        assertThatThrownBy(() -> ask("SELECT nothing FROM alarms"))
                .hasMessage("The query uses a column that does not exist").hasNoCause();
        assertReason(Reason.INVALID, () -> ask("SELECT 1 / 0"));
        assertReason(Reason.INVALID, () -> ask("SELECT status::numeric FROM alarms"));
    }

    /** Instructions that do not match the database would teach the AI to make mistakes. */
    @Test
    void theInstructionsDescribeExactlyTheRealColumnsAndCodes() {
        String text = prompt.instructions();
        String tables = text.substring(text.indexOf("TABLES"), text.indexOf("RULES"));
        for (String view : SqlChecker.VIEWS) {
            String section = tables.substring(tables.indexOf("\n" + view + ":")).split("\n\n")[0];
            for (String column : ask("SELECT * FROM " + view + " LIMIT 1").columns()) {
                assertThat(section).as(view).containsPattern("\\b" + column + "\\b");
            }
        }
        for (List<Object> row : ask("SELECT DISTINCT alarm_code FROM alarms").rows()) {
            assertThat(tables).contains("'" + row.get(0) + "'");
        }
    }

    @Test
    void theExamplesInTheInstructionsWork() {
        List<String> examples = prompt.instructions().lines().filter(line -> line.startsWith("SQL: ")).toList();
        assertThat(examples).hasSize(3);
        for (String example : examples) {
            assertThat(ask(example.substring(5)).rows()).as(example).isNotEmpty();
        }
    }
}
