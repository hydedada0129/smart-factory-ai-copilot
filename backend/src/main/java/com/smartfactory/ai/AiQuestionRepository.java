/* Responsibility: the question history (table ai_queries), which also carries the daily limits. Rows are never changed. */
package com.smartfactory.ai;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

import com.smartfactory.ai.AiQuestion.Outcome;
import com.smartfactory.common.PageRequest;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AiQuestionRepository {

    /** {@code byUser} counts one user's questions, {@code modelCalls} everybody's calls to the AI, both in the last 24 hours. */
    public record Usage(int byUser, int modelCalls) {
    }

    private static final String MINE_OR_ALL = "WHERE CAST(:user AS bigint) IS NULL OR q.user_id = :user ";

    private final JdbcClient jdbc;

    public AiQuestionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long save(long userId, String question, Outcome outcome, String sql, Integer rows, long millis, int modelCalls,
                     String model) {
        return jdbc.sql("""
                INSERT INTO ai_queries (user_id, question, outcome, sql_text, row_count, duration_ms, model_calls, model)
                VALUES (:user, :question, :outcome, :sql, :rows, :millis, :calls, :model) RETURNING id
                """)
                .param("user", userId).param("question", question).param("outcome", outcome.name())
                .param("sql", sql, Types.VARCHAR).param("rows", rows, Types.INTEGER).param("millis", millis)
                .param("calls", modelCalls).param("model", model)
                .query(Long.class).single();
    }

    public Usage lastDay(long userId) {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE user_id = :user) AS by_user, coalesce(sum(model_calls), 0) AS calls
                FROM ai_queries WHERE asked_at > now() - INTERVAL '24 hours'
                """)
                .param("user", userId)
                .query((rs, i) -> new Usage(rs.getInt("by_user"), rs.getInt("calls"))).single();
    }

    /** {@code userId} null: everybody's questions. */
    public List<AiQuestion> page(Long userId, PageRequest page) {
        return jdbc.sql("""
                SELECT q.*, u.username FROM ai_queries q JOIN users u ON u.id = q.user_id
                """ + MINE_OR_ALL + "ORDER BY q.id DESC LIMIT :limit OFFSET :offset")
                .param("user", userId, Types.BIGINT).param("limit", page.size()).param("offset", page.offset())
                .query(AiQuestionRepository::map).list();
    }

    public long count(Long userId) {
        return jdbc.sql("SELECT count(*) FROM ai_queries q " + MINE_OR_ALL)
                .param("user", userId, Types.BIGINT).query(Long.class).single();
    }

    private static AiQuestion map(ResultSet rs, int row) throws SQLException {
        return new AiQuestion(rs.getLong("id"), rs.getTimestamp("asked_at").toInstant(), rs.getString("username"),
                rs.getString("question"), Outcome.valueOf(rs.getString("outcome")), rs.getString("sql_text"),
                rs.getObject("row_count", Integer.class), rs.getInt("duration_ms"), rs.getString("model"));
    }
}
