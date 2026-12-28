/*
 * Responsibility: writes and reads audit_logs. There is no update or delete, and the database account
 * would refuse one.
 */
package com.smartfactory.audit;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@Repository
public class AuditLog {

    public enum Outcome {
        SUCCESS, DENIED, FAILED
    }

    public record Entry(long id, Instant occurredAt, String username, String action, String targetType,
                        String targetId, Outcome outcome, String sourceIp, JsonNode details) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public AuditLog(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** {@code userId} is null when nobody is identified, e.g. a login with an unknown name. */
    public void record(Long userId, String action, Outcome outcome, String sourceIp, Map<String, ?> details) {
        record(userId, action, null, null, outcome, sourceIp, details);
    }

    public void record(Long userId, String action, String targetType, String targetId, Outcome outcome,
                       String sourceIp, Map<String, ?> details) {
        jdbc.sql("""
                INSERT INTO audit_logs (user_id, action, target_type, target_id, outcome, source_ip, details)
                VALUES (:userId, :action, :targetType, :targetId, :outcome, CAST(:ip AS inet), CAST(:details AS jsonb))
                """)
                .param("userId", userId)
                .param("action", action)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("outcome", outcome.name())
                .param("ip", sourceIp)
                .param("details", write(details))
                .update();
    }

    /** Newest first. */
    public List<Entry> page(int limit, long offset) {
        return jdbc.sql("""
                SELECT a.id, a.occurred_at, u.username, a.action, a.target_type, a.target_id, a.outcome,
                       host(a.source_ip) AS ip, a.details
                FROM audit_logs a LEFT JOIN users u ON u.id = a.user_id
                ORDER BY a.occurred_at DESC, a.id DESC LIMIT :limit OFFSET :offset
                """)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, i) -> new Entry(rs.getLong("id"), rs.getTimestamp("occurred_at").toInstant(),
                        rs.getString("username"), rs.getString("action"), rs.getString("target_type"),
                        rs.getString("target_id"), Outcome.valueOf(rs.getString("outcome")), rs.getString("ip"),
                        read(rs.getString("details"))))
                .list();
    }

    public long count() {
        return jdbc.sql("SELECT count(*) FROM audit_logs").query(Long.class).single();
    }

    private String write(Map<String, ?> details) {
        try {
            return json.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Audit details must be plain values", e);
        }
    }

    private JsonNode read(String details) {
        try {
            return json.readTree(details);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("audit_logs.details is not JSON", e);
        }
    }
}
