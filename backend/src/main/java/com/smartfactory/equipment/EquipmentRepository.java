/*
 * Responsibility: reads machines and their status. The current status is the entry with the latest event
 * time, never the entry that arrived last, so late events cannot change it. See docs/data-rules.md.
 */
package com.smartfactory.equipment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.smartfactory.common.FactoryCalendar.Period;

@Repository
public class EquipmentRepository {

    /** Equal event times are resolved by arrival: the later entry wins. */
    private static final String SELECT = """
            SELECT e.id, e.equipment_code, e.name, e.equipment_type, e.location, e.temperature_max, e.vibration_max,
                   s.status, s.started_at
            FROM equipment e
            LEFT JOIN LATERAL (
                SELECT status, started_at FROM equipment_status_history h
                WHERE h.equipment_id = e.id
                ORDER BY h.started_at DESC, h.id DESC
                LIMIT 1) s ON TRUE
            """;

    private final JdbcClient jdbc;

    public EquipmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Equipment> findAll() {
        return jdbc.sql(SELECT + "ORDER BY e.equipment_code").query(EquipmentRepository::map).list();
    }

    public Optional<Equipment> findById(long id) {
        return jdbc.sql(SELECT + "WHERE e.id = :id").param("id", id).query(EquipmentRepository::map).optional();
    }

    /** Every period that touches the range, oldest first. Periods are not cut off at the range's edges. */
    public List<StatusPeriod> statusPeriods(long equipmentId, Period range) {
        return jdbc.sql("""
                SELECT status, started_at, ended_at FROM (
                    SELECT id, status, started_at, LEAD(started_at) OVER (ORDER BY started_at, id) AS ended_at
                    FROM equipment_status_history
                    WHERE equipment_id = :id) p
                WHERE started_at < :end
                  AND (ended_at IS NULL OR (ended_at > :start AND ended_at > started_at))
                ORDER BY started_at, id
                """)
                .param("id", equipmentId)
                .param("start", range.sqlStart())
                .param("end", range.sqlEnd())
                .query((rs, i) -> new StatusPeriod(rs.getString("status"), instant(rs, "started_at"),
                        instant(rs, "ended_at")))
                .list();
    }

    private static Equipment map(ResultSet rs, int row) throws SQLException {
        return new Equipment(rs.getLong("id"), rs.getString("equipment_code"), rs.getString("name"),
                rs.getString("equipment_type"), rs.getString("location"), rs.getBigDecimal("temperature_max"),
                rs.getBigDecimal("vibration_max"), rs.getString("status"), instant(rs, "started_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
