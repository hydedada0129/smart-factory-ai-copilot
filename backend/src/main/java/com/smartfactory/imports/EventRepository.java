/*
 * Responsibility: bulk reads and writes for imported machine events, status history and alarms.
 */
package com.smartfactory.imports;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.smartfactory.rules.AlarmTimeline.Period;

@Repository
public class EventRepository {

    public record EventKey(long equipmentId, String eventId) {
    }

    public record AlarmKey(long equipmentId, long alarmCodeId) {
    }

    public record NewEvent(EventKey key, String type, String payloadHash, Instant at) {
    }

    public record NewStatus(EventKey event, String status, Instant at) {
    }

    /** {@code endedAt} is null while the machine still reports the problem. */
    public record NewAlarm(EventKey event, AlarmKey alarm, Instant raisedAt, Instant endedAt) {
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    public EventRepository(JdbcClient jdbc, JdbcTemplate batch) {
        this.jdbc = jdbc;
        this.batch = batch;
    }

    public Map<EventKey, String> payloadHashes(List<EventKey> keys) {
        Map<EventKey, String> found = new HashMap<>();
        jdbc.sql("""
                SELECT e.equipment_id, e.event_id, e.payload_hash
                FROM (SELECT DISTINCT * FROM unnest(CAST(:equipment AS bigint[]), CAST(:events AS varchar[])))
                     AS k(equipment_id, event_id)
                JOIN equipment_events e USING (equipment_id, event_id)
                """)
                .param("equipment", keys.stream().map(EventKey::equipmentId).toArray(Long[]::new))
                .param("events", keys.stream().map(EventKey::eventId).toArray(String[]::new))
                .query(rs -> {
                    found.put(new EventKey(rs.getLong("equipment_id"), rs.getString("event_id")),
                            rs.getString("payload_hash"));
                });
        return found;
    }

    /** Every recorded alarm of these machines, by machine and alarm code. */
    public Map<AlarmKey, List<Period>> alarms(List<Long> equipmentIds) {
        Map<AlarmKey, List<Period>> found = new HashMap<>();
        jdbc.sql("""
                SELECT id, equipment_id, alarm_code_id, raised_at, condition_ended_at FROM alarms
                WHERE equipment_id = ANY(:equipment)
                """)
                .param("equipment", equipmentIds.toArray(Long[]::new))
                .query(rs -> {
                    Timestamp ended = rs.getTimestamp("condition_ended_at");
                    found.computeIfAbsent(new AlarmKey(rs.getLong("equipment_id"), rs.getLong("alarm_code_id")),
                                    k -> new ArrayList<>())
                            .add(new Period(rs.getLong("id"), rs.getTimestamp("raised_at").toInstant(),
                                    ended == null ? null : ended.toInstant()));
                });
        return found;
    }

    /** Returns the new database ids. */
    public Map<EventKey, Long> insertEvents(long batchId, List<NewEvent> events) {
        batch.batchUpdate("""
                INSERT INTO equipment_events (equipment_id, event_id, event_type, payload_hash, occurred_at, import_batch_id)
                VALUES (?, ?, ?, ?, CAST(? AS timestamptz), ?)
                """, events, 1000, (ps, e) -> {
            ps.setLong(1, e.key().equipmentId());
            ps.setString(2, e.key().eventId());
            ps.setString(3, e.type());
            ps.setString(4, e.payloadHash());
            ps.setTimestamp(5, Timestamp.from(e.at()));
            ps.setLong(6, batchId);
        });
        Map<EventKey, Long> ids = new HashMap<>();
        jdbc.sql("""
                SELECT e.id, e.equipment_id, e.event_id
                FROM unnest(CAST(:equipment AS bigint[]), CAST(:events AS varchar[])) AS k(equipment_id, event_id)
                JOIN equipment_events e USING (equipment_id, event_id)
                """)
                .param("equipment", events.stream().map(e -> e.key().equipmentId()).toArray(Long[]::new))
                .param("events", events.stream().map(e -> e.key().eventId()).toArray(String[]::new))
                .query(rs -> {
                    ids.put(new EventKey(rs.getLong("equipment_id"), rs.getString("event_id")), rs.getLong("id"));
                });
        return ids;
    }

    /** Inserted in the given order: for equal times, the later one becomes the current status. */
    public void insertStatuses(List<NewStatus> statuses, Map<EventKey, Long> eventIds) {
        batch.batchUpdate("""
                INSERT INTO equipment_status_history (equipment_id, status, started_at, event_id)
                VALUES (?, ?, CAST(? AS timestamptz), ?)
                """, statuses, 1000, (ps, s) -> {
            ps.setLong(1, s.event().equipmentId());
            ps.setString(2, s.status());
            ps.setTimestamp(3, Timestamp.from(s.at()));
            ps.setLong(4, eventIds.get(s.event()));
        });
    }

    public void insertAlarms(List<NewAlarm> alarms, Map<EventKey, Long> eventIds) {
        batch.batchUpdate("""
                INSERT INTO alarms (equipment_id, alarm_code_id, status, raised_event_id, raised_at, condition_ended_at)
                VALUES (?, ?, 'RAISED', ?, CAST(? AS timestamptz), CAST(? AS timestamptz))
                """, alarms, 1000, (ps, a) -> {
            ps.setLong(1, a.alarm().equipmentId());
            ps.setLong(2, a.alarm().alarmCodeId());
            ps.setLong(3, eventIds.get(a.event()));
            ps.setTimestamp(4, Timestamp.from(a.raisedAt()));
            ps.setTimestamp(5, a.endedAt() == null ? null : Timestamp.from(a.endedAt()));
        });
    }

    /** For alarms recorded by an earlier import. Must run before insertAlarms: it frees the active slot. */
    public void endAlarms(Map<Long, Instant> endedAtByAlarmId) {
        batch.batchUpdate("UPDATE alarms SET condition_ended_at = ? WHERE id = ? AND condition_ended_at IS NULL",
                List.copyOf(endedAtByAlarmId.entrySet()), 1000, (ps, e) -> {
                    ps.setTimestamp(1, Timestamp.from(e.getValue()));
                    ps.setLong(2, e.getKey());
                });
    }
}
