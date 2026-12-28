/*
 * Responsibility: PostgreSQL access to alarms. Each status change is a single UPDATE that also checks the
 * current status, so of two people acting at the same moment exactly one succeeds.
 */
package com.smartfactory.alarm;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

import com.smartfactory.common.PageRequest;

@Repository
public class AlarmRepository {

    private static final String SELECT = """
            SELECT a.id, a.equipment_id, e.equipment_code, c.code, c.name, c.severity, a.status, a.raised_at,
                   a.condition_ended_at, a.acknowledged_at, ack.display_name AS acknowledged_by, a.cleared_at,
                   clr.display_name AS cleared_by, a.note
            FROM alarms a
            JOIN equipment e ON e.id = a.equipment_id
            JOIN alarm_codes c ON c.id = a.alarm_code_id
            LEFT JOIN users ack ON ack.id = a.acknowledged_by
            LEFT JOIN users clr ON clr.id = a.cleared_by
            """;

    private static final String MATCHES = """
            WHERE (CAST(:equipmentId AS bigint) IS NULL OR a.equipment_id = :equipmentId)
              AND (CAST(:status AS varchar) IS NULL OR a.status = :status)
              AND (CAST(:severity AS varchar) IS NULL OR c.severity = :severity)
              AND (CAST(:start AS timestamptz) IS NULL OR (a.raised_at >= :start AND a.raised_at < :end))
            """;

    private final JdbcClient jdbc;

    public AlarmRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Newest first. */
    public List<Alarm> page(AlarmFilter filter, PageRequest page) {
        return bind(jdbc.sql(SELECT + MATCHES + "ORDER BY a.raised_at DESC, a.id DESC LIMIT :limit OFFSET :offset"),
                filter)
                .param("limit", page.size())
                .param("offset", page.offset())
                .query(AlarmRepository::map).list();
    }

    public long count(AlarmFilter filter) {
        return bind(jdbc.sql("SELECT count(*) FROM alarms a JOIN alarm_codes c ON c.id = a.alarm_code_id " + MATCHES),
                filter).query(Long.class).single();
    }

    public Optional<Alarm> findById(long id) {
        return jdbc.sql(SELECT + "WHERE a.id = :id").param("id", id).query(AlarmRepository::map).optional();
    }

    /** GREATEST: a machine's clock may run up to 5 minutes ahead (docs/data-rules.md). */
    public boolean acknowledge(long id, long userId) {
        return jdbc.sql("""
                UPDATE alarms SET status = 'ACKNOWLEDGED', acknowledged_by = :user,
                                  acknowledged_at = GREATEST(now(), raised_at)
                WHERE id = :id AND status = 'RAISED'
                """)
                .param("id", id).param("user", userId).update() == 1;
    }

    public boolean clear(long id, long userId, String note) {
        return jdbc.sql("""
                UPDATE alarms SET status = 'CLEARED', cleared_by = :user, note = :note,
                                  cleared_at = GREATEST(now(), acknowledged_at, condition_ended_at)
                WHERE id = :id AND status = 'ACKNOWLEDGED' AND condition_ended_at IS NOT NULL
                """)
                .param("id", id).param("user", userId).param("note", note, Types.VARCHAR).update() == 1;
    }

    private static StatementSpec bind(StatementSpec sql, AlarmFilter filter) {
        return sql
                .param("equipmentId", filter.equipmentId(), Types.BIGINT)
                .param("status", name(filter.status()), Types.VARCHAR)
                .param("severity", name(filter.severity()), Types.VARCHAR)
                .param("start", filter.raisedIn() == null ? null : filter.raisedIn().sqlStart(),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .param("end", filter.raisedIn() == null ? null : filter.raisedIn().sqlEnd(),
                        Types.TIMESTAMP_WITH_TIMEZONE);
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static Alarm map(ResultSet rs, int row) throws SQLException {
        return new Alarm(rs.getLong("id"), rs.getLong("equipment_id"), rs.getString("equipment_code"),
                rs.getString("code"), rs.getString("name"), Severity.valueOf(rs.getString("severity")),
                AlarmStatus.valueOf(rs.getString("status")), instant(rs, "raised_at"),
                instant(rs, "condition_ended_at"), instant(rs, "acknowledged_at"), rs.getString("acknowledged_by"),
                instant(rs, "cleared_at"), rs.getString("cleared_by"), rs.getString("note"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
