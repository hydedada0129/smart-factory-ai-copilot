/*
 * Responsibility: reads lots, their runs, and the alarms that overlap a run.
 */
package com.smartfactory.lot;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.smartfactory.alarm.Severity;
import com.smartfactory.common.PageRequest;
import com.smartfactory.common.Yield;
import com.smartfactory.lot.LotTrace.Run;
import com.smartfactory.lot.LotTrace.RunAlarm;

@Repository
public class LotRepository {

    private static final String SELECT = """
            SELECT l.id, l.lot_code, p.product_code, p.name AS product_name, l.quantity, r.runs, r.started_at,
                   r.ended_at, r.units_total, r.units_passed
            FROM production_lots l
            JOIN products p ON p.id = l.product_id
            CROSS JOIN LATERAL (
                SELECT count(*) AS runs, min(started_at) AS started_at, max(ended_at) AS ended_at,
                       coalesce(sum(units_total), 0) AS units_total, coalesce(sum(units_passed), 0) AS units_passed
                FROM lot_equipment_runs WHERE lot_id = l.id) r
            """;

    /** strpos, not LIKE: "_" is common in lot codes and would be a wildcard. */
    private static final String MATCHES =
            "WHERE CAST(:search AS varchar) IS NULL OR strpos(lower(l.lot_code), lower(:search)) > 0 ";

    private final JdbcClient jdbc;

    public LotRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Lots that started last come first. */
    public List<Lot> page(String search, PageRequest page) {
        return jdbc.sql(SELECT + MATCHES + "ORDER BY r.started_at DESC NULLS LAST, l.id DESC LIMIT :limit OFFSET :offset")
                .param("search", search, Types.VARCHAR).param("limit", page.size()).param("offset", page.offset())
                .query(LotRepository::map).list();
    }

    public long count(String search) {
        return jdbc.sql("SELECT count(*) FROM production_lots l " + MATCHES)
                .param("search", search, Types.VARCHAR).query(Long.class).single();
    }

    public Optional<Lot> findByCode(String code) {
        return jdbc.sql(SELECT + "WHERE l.lot_code = :code").param("code", code)
                .query(LotRepository::map).optional();
    }

    /** In step order. */
    public List<Run> runs(long lotId) {
        Map<Integer, List<RunAlarm>> alarms = alarmsByStep(lotId);
        return jdbc.sql("""
                SELECT r.step_no, r.equipment_id, e.equipment_code, e.name, r.started_at, r.ended_at, r.units_total,
                       r.units_passed
                FROM lot_equipment_runs r JOIN equipment e ON e.id = r.equipment_id
                WHERE r.lot_id = :lot ORDER BY r.step_no
                """)
                .param("lot", lotId)
                .query((rs, i) -> new Run(rs.getInt("step_no"), rs.getLong("equipment_id"),
                        rs.getString("equipment_code"), rs.getString("name"), instant(rs, "started_at"),
                        instant(rs, "ended_at"), rs.getInt("units_total"), rs.getInt("units_passed"),
                        Yield.percent(rs.getInt("units_passed"), rs.getInt("units_total")),
                        alarms.getOrDefault(rs.getInt("step_no"), List.of())))
                .list();
    }

    /** An alarm counts if it was active at any moment of the run, even if it was raised before the run began. */
    private Map<Integer, List<RunAlarm>> alarmsByStep(long lotId) {
        Map<Integer, List<RunAlarm>> found = new HashMap<>();
        jdbc.sql("""
                SELECT r.step_no, a.id, c.code, c.name, c.severity, a.raised_at, a.condition_ended_at
                FROM lot_equipment_runs r
                JOIN alarms a ON a.equipment_id = r.equipment_id AND a.raised_at < r.ended_at
                             AND (a.condition_ended_at IS NULL OR a.condition_ended_at > r.started_at)
                JOIN alarm_codes c ON c.id = a.alarm_code_id
                WHERE r.lot_id = :lot ORDER BY a.raised_at, a.id
                """)
                .param("lot", lotId)
                .query(rs -> {
                    found.computeIfAbsent(rs.getInt("step_no"), k -> new ArrayList<>())
                            .add(new RunAlarm(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                                    Severity.valueOf(rs.getString("severity")), instant(rs, "raised_at"),
                                    instant(rs, "condition_ended_at")));
                });
        return found;
    }

    private static Lot map(ResultSet rs, int row) throws SQLException {
        return new Lot(rs.getLong("id"), rs.getString("lot_code"), rs.getString("product_code"),
                rs.getString("product_name"), rs.getInt("quantity"), rs.getInt("runs"), instant(rs, "started_at"),
                instant(rs, "ended_at"), Yield.percent(rs.getLong("units_passed"), rs.getLong("units_total")));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
