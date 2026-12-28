/*
 * Responsibility: reads machine status. The current status is the entry with the latest event time,
 * never the entry that arrived last, so late events cannot change it. See docs/data-rules.md.
 */
package com.smartfactory.equipment;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class EquipmentStatusRepository {

    private final JdbcClient jdbc;

    public EquipmentStatusRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Equal event times are resolved by arrival: the later entry wins. */
    public Optional<String> currentStatus(long equipmentId) {
        return jdbc.sql("""
                SELECT status FROM equipment_status_history
                WHERE equipment_id = :id
                ORDER BY started_at DESC, id DESC
                LIMIT 1
                """)
                .param("id", equipmentId)
                .query(String.class)
                .optional();
    }
}
