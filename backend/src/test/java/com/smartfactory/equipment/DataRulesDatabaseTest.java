/*
 * Responsibility: executable version of docs/data-rules.md for the rules PostgreSQL enforces, using
 * the backend's own limited account. Every test is rolled back. Needs a seeded database.
 */
package com.smartfactory.equipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class DataRulesDatabaseTest {

    private static final long MACHINE = 1;

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private EquipmentRepository equipment;

    private void recordStatus(String status, String when) {
        long event = jdbc.sql("""
                INSERT INTO equipment_events (equipment_id, event_id, event_type, payload_hash, occurred_at)
                VALUES (:m, :id, 'STATUS_CHANGED', repeat('0', 64), %s) RETURNING id
                """.formatted(when))
                .param("m", MACHINE).param("id", "T-" + UUID.randomUUID()).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO equipment_status_history (equipment_id, status, started_at, event_id)
                SELECT equipment_id, :status, occurred_at, id FROM equipment_events WHERE id = :event
                """)
                .param("status", status).param("event", event).update();
    }

    private Optional<String> currentStatus() {
        return equipment.findById(MACHINE).map(Equipment::status);
    }

    private long historySize() {
        return jdbc.sql("SELECT count(*) FROM equipment_status_history WHERE equipment_id = :m")
                .param("m", MACHINE).query(Long.class).single();
    }

    @Test
    void lateStatusEventIsKeptInHistoryButDoesNotChangeTheCurrentStatus() {
        recordStatus("MAINTENANCE", "now()");
        long before = historySize();

        recordStatus("DOWN", "now() - INTERVAL '2 hours'");

        assertThat(historySize()).isEqualTo(before + 1);
        assertThat(currentStatus()).contains("MAINTENANCE");
    }

    @Test
    void newerStatusEventChangesTheCurrentStatus() {
        recordStatus("MAINTENANCE", "now() - INTERVAL '1 minute'");
        recordStatus("IDLE", "now()");

        assertThat(currentStatus()).contains("IDLE");
    }

    @Test
    void lateStatusEventShortensThePeriodItFallsInto() {
        recordStatus("RUNNING", "now() - INTERVAL '3 hours'");
        recordStatus("IDLE", "now()");
        recordStatus("DOWN", "now() - INTERVAL '1 hour'");

        assertThat(jdbc.sql("""
                SELECT EXTRACT(EPOCH FROM ended_at - started_at)::int / 3600 FROM (
                    SELECT status, started_at, LEAD(started_at) OVER (ORDER BY started_at, id) AS ended_at
                    FROM equipment_status_history WHERE equipment_id = :m) p
                WHERE status = 'RUNNING' ORDER BY started_at DESC LIMIT 1
                """).param("m", MACHINE).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void conflictingMeasurementLeavesTheStoredValueUntouched() {
        var stored = jdbc.sql("SELECT id, temperature_c FROM measurements ORDER BY id LIMIT 1").query().singleRow();

        int inserted = jdbc.sql("""
                INSERT INTO measurements (equipment_id, recorded_at, temperature_c, vibration_mm_s)
                SELECT equipment_id, recorded_at, 299, vibration_mm_s FROM measurements WHERE id = :id
                ON CONFLICT (equipment_id, recorded_at) DO NOTHING
                """).param("id", stored.get("id")).update();

        assertThat(inserted).isZero();
        assertThat(jdbc.sql("SELECT temperature_c FROM measurements WHERE id = :id").param("id", stored.get("id"))
                .query(BigDecimal.class).single()).isEqualTo(stored.get("temperature_c"));
    }

    @Test
    void theBackendAccountCannotOverwriteAMeasurement() {
        assertThatThrownBy(() -> jdbc.sql("UPDATE measurements SET temperature_c = 0 WHERE id = 1").update())
                .hasStackTraceContaining("permission denied");
    }
}
