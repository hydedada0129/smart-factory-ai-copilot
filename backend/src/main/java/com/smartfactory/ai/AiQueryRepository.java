/*
 * Responsibility: runs a checked query with the AI's own database account, which can only read the views in
 * schema "ai". It has its own small connection pool, so slow questions cannot use up the backend's connections.
 */
package com.smartfactory.ai;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import com.smartfactory.ai.AiSqlException.Reason;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

@Repository
public class AiQueryRepository implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(AiQueryRepository.class);
    private static final int MAX_COLUMNS = 20;
    private static final int MAX_CHARACTERS = 500_000;

    private final HikariDataSource dataSource;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate readOnly;
    private final String zone;

    public AiQueryRepository(@Value("${spring.datasource.url}") String url,
                             @Value("${smartfactory.ai.db-user}") String user,
                             @Value("${smartfactory.ai.db-password}") String password,
                             @Value("${smartfactory.time-zone}") String zone) {
        Assert.hasText(user, "AI_DB_USER is empty; run scripts/init-env.sh");
        Assert.hasText(password, "AI_DB_PASSWORD is empty; run scripts/init-env.sh");
        HikariConfig config = new HikariConfig();
        config.setPoolName("ai-reader");
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(3);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(3000);
        config.setInitializationFailTimeout(-1);    // connect on first use, not at startup
        this.dataSource = new HikariDataSource(config);
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.setMaxRows(SqlChecker.MAX_ROWS + 1);
        jdbc.setFetchSize(10);                      // very large values are noticed before they fill the memory
        DataSourceTransactionManager transactions = new DataSourceTransactionManager(dataSource);
        transactions.setEnforceReadOnly(true);
        this.readOnly = new TransactionTemplate(transactions);
        readOnly.setReadOnly(true);
        this.zone = zone;
    }

    /** {@code checkedSql} must come from {@link SqlChecker#check}. */
    public QueryResult run(String checkedSql) {
        try {
            return readOnly.execute(status -> {
                // Set again for every query: the driver sends its own time zone when it connects.
                jdbc.query("SELECT set_config('TimeZone', ?, true), set_config('statement_timeout', '3s', true), "
                        + "set_config('search_path', 'ai', true)", rs -> { }, zone);
                return jdbc.query(checkedSql, AiQueryRepository::read);
            });
        } catch (DataAccessException | TransactionException e) {
            throw explain(e);
        }
    }

    private static QueryResult read(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int width = meta.getColumnCount();
        if (width > MAX_COLUMNS) {
            throw new AiSqlException(Reason.TOO_LARGE, "The answer has more than " + MAX_COLUMNS + " columns");
        }
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= width; i++) {
            columns.add(meta.getColumnLabel(i));
        }
        List<List<Object>> rows = new ArrayList<>();
        long characters = 0;
        while (rs.next()) {
            if (rows.size() == SqlChecker.MAX_ROWS) {
                return new QueryResult(columns, rows, true);
            }
            List<Object> row = new ArrayList<>(width);
            for (int i = 1; i <= width; i++) {
                Object value = value(rs, i, meta.getColumnTypeName(i));
                characters += value == null ? 0 : value.toString().length();
                row.add(value);
            }
            if (characters > MAX_CHARACTERS) {
                throw new AiSqlException(Reason.TOO_LARGE, "The answer is too large");
            }
            rows.add(row);
        }
        return new QueryResult(columns, rows, false);
    }

    /** Numbers and booleans stay as they are, times become UTC instants, everything else becomes text. */
    private static Object value(ResultSet rs, int column, String type) throws SQLException {
        return switch (type) {
            case "timestamptz" -> {
                OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
                yield time == null ? null : time.toInstant();
            }
            case "date" -> rs.getObject(column, LocalDate.class);
            case "int2", "int4", "int8", "numeric", "float4", "float8", "bool" -> rs.getObject(column);
            default -> rs.getString(column);
        };
    }

    /** The details go to the log only. */
    private static AiSqlException explain(RuntimeException e) {
        String state = e instanceof DataAccessException data && data.getMostSpecificCause() instanceof SQLException sql
                && sql.getSQLState() != null ? sql.getSQLState() : "";
        log.info("AI query failed with SQL state '{}'", state);
        return switch (state) {
            case "57014", "53400" -> new AiSqlException(Reason.TOO_LARGE, "The query took too long; ask for a shorter period");
            case "42501", "25006" -> new AiSqlException(Reason.NOT_ALLOWED, "The query is not allowed");
            case "42703" -> new AiSqlException(Reason.INVALID, "The query uses a column that does not exist");
            default -> state.startsWith("42") || state.startsWith("22")
                    ? new AiSqlException(Reason.INVALID, "The query does not fit the data")
                    : new AiSqlException(Reason.UNAVAILABLE, "The database is not available right now");
        };
    }

    @Override
    public void destroy() {
        dataSource.close();
    }
}
