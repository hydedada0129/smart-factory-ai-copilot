/*
 * Responsibility: docs/data-rules.md applied to whole files: duplicates, conflicts, late events and the
 * alarm lifecycle, stored in PostgreSQL. Every test is rolled back. Needs a seeded database.
 */
package com.smartfactory.imports;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import com.smartfactory.equipment.EquipmentRepository;
import com.smartfactory.imports.CleanedFile.Rejection;
import com.smartfactory.imports.RowWriter.Result;

@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class RowWritersTest {

    /** Before the seeded period, so seeded alarms and readings do not interfere. */
    private static final String DAY = "2020-01-05T";

    @Autowired
    private EventWriter events;
    @Autowired
    private MeasurementWriter measurements;
    @Autowired
    private LotRunWriter lots;
    @Autowired
    private ImportBatchRepository batches;
    @Autowired
    private EquipmentRepository equipment;
    @Autowired
    private JdbcClient jdbc;

    private long batchId;
    private long etch;

    @BeforeEach
    void startBatch() {
        batchId = batches.start(ImportType.EQUIPMENT_EVENTS, "test.csv", sha(), 1).orElseThrow();
        etch = jdbc.sql("SELECT id FROM equipment WHERE equipment_code = 'ETCH-01'").query(Long.class).single();
        // No later alarm may exist, or a new one without an end would rightly be refused.
        assertThat(jdbc.sql("SELECT count(*) FROM alarms WHERE equipment_id = :etch AND alarm_code_id = 6")
                .param("etch", etch).query(Long.class).single()).as("ETCH-01 has no seeded COMM_LOST alarm").isZero();
    }

    private static String sha() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }

    private Result importEvents(String... lines) {
        return events.write(batchId, CsvRows.of(CsvRows.EVENTS, lines));
    }

    private static String raised(String id, String time) {
        return id + ",ETCH-01,ALARM_RAISED," + DAY + time + "Z,,COMM_LOST";
    }

    private static String ended(String id, String time) {
        return id + ",ETCH-01,ALARM_ENDED," + DAY + time + "Z,,COMM_LOST";
    }

    private static void assertRejected(Result result, String... rowAndReason) {
        assertThat(result.rejected().stream().map((Rejection r) -> r.rowNumber() + " " + r.reason()))
                .containsExactlyInAnyOrder(rowAndReason);
    }

    /** E.g. "09:00-10:00", or "09:00-" while active. */
    private List<String> alarms() {
        return jdbc.sql("""
                SELECT to_char(raised_at AT TIME ZONE 'UTC', 'HH24:MI') || '-' ||
                       coalesce(to_char(condition_ended_at AT TIME ZONE 'UTC', 'HH24:MI'), '')
                FROM alarms WHERE equipment_id = :etch AND alarm_code_id = 6 ORDER BY raised_at
                """).param("etch", etch).query(String.class).list();
    }

    @Test
    void appliesEventsInTimeOrderWhateverTheFileOrder() {
        Result result = importEvents(ended("A2", "10:00:00"), raised("A3", "11:00:00"), raised("A1", "09:00:00"));
        assertThat(result.accepted()).isEqualTo(3);
        assertThat(alarms()).containsExactly("09:00-10:00", "11:00-");
    }

    @Test
    void aLaterFileCanEndAnActiveAlarm() {
        importEvents(raised("A1", "09:00:00"));
        assertThat(importEvents(ended("A2", "10:00:00")).accepted()).isEqualTo(1);
        assertThat(alarms()).containsExactly("09:00-10:00");
    }

    @Test
    void refusesASecondRaiseWhileActiveButStillAcceptsTheEnd() {
        Result result = importEvents(raised("A1", "09:00:00"), raised("A2", "09:30:00"), ended("A3", "10:00:00"));
        assertRejected(result, "3 ALARM_ALREADY_ACTIVE");
        assertThat(alarms()).containsExactly("09:00-10:00");
    }

    @Test
    void endingAnActiveAlarmMakesRoomForANewOneInTheSameFile() {
        importEvents(raised("A1", "09:00:00"));
        assertThat(importEvents(ended("A2", "10:00:00"), raised("A3", "10:00:00")).accepted()).isEqualTo(2);
        assertThat(alarms()).containsExactly("09:00-10:00", "10:00-");
    }

    @Test
    void lateAlarms() {
        importEvents(raised("A1", "12:00:00"));
        assertRejected(importEvents(raised("B1", "08:00:00")), "2 ALARM_ALREADY_ACTIVE");
        assertThat(importEvents(raised("B2", "08:00:00"), ended("B3", "09:00:00")).accepted()).isEqualTo(2);
        assertRejected(importEvents(raised("B4", "08:30:00"), ended("B5", "08:45:00")),
                "2 ALARM_ALREADY_ACTIVE", "3 NO_ACTIVE_ALARM");
        assertThat(alarms()).containsExactly("08:00-09:00", "12:00-");
    }

    @Test
    void endWithoutAnActiveAlarmIsRefused() {
        assertRejected(importEvents(ended("A1", "10:00:00")), "2 NO_ACTIVE_ALARM");
        assertRejected(importEvents(raised("A2", "11:00:00"), ended("A3", "10:59:59")), "3 NO_ACTIVE_ALARM");
    }

    @Test
    void resentAndConflictingEventIds() {
        Result first = importEvents(raised("A1", "09:00:00"), raised("A1", "09:00:00"), raised("A1", "09:01:00"));
        assertThat(first.accepted()).isEqualTo(1);
        assertThat(first.duplicates()).isEqualTo(1);
        assertRejected(first, "4 EVENT_ID_CONFLICT");

        Result again = importEvents(raised("A1", "09:00:00"), ended("A1", "09:00:00"));
        assertThat(again.duplicates()).isEqualTo(1);
        assertRejected(again, "3 EVENT_ID_CONFLICT");
    }

    @Test
    void aRepeatOfARefusedRowIsNotCountedAsStored() {
        Result result = importEvents(ended("A1", "10:00:00"), ended("A1", "10:00:00"));
        assertThat(result.duplicates()).isZero();
        assertRejected(result, "2 NO_ACTIVE_ALARM", "3 NO_ACTIVE_ALARM");
    }

    @Test
    void theSameEventIdOnAnotherMachineIsAnotherEvent() {
        Result result = importEvents("A1,ETCH-01,STATUS_CHANGED," + DAY + "09:00:00Z,IDLE,",
                "A1,ETCH-02,STATUS_CHANGED," + DAY + "09:00:00Z,DOWN,");
        assertThat(result.accepted()).isEqualTo(2);
    }

    @Test
    void lateStatusDoesNotChangeTheCurrentOneAndUnknownCodesAreRefused() {
        String before = equipment.findById(etch).orElseThrow().status();
        Result result = importEvents("A1,ETCH-01,STATUS_CHANGED," + DAY + "09:00:00Z,DOWN,",
                "A2,NOPE-1,STATUS_CHANGED," + DAY + "09:00:00Z,DOWN,",
                "A3,ETCH-01,ALARM_RAISED," + DAY + "09:00:00Z,,NOPE");
        assertThat(result.accepted()).isEqualTo(1);
        assertRejected(result, "3 UNKNOWN_EQUIPMENT", "4 UNKNOWN_ALARM_CODE");
        assertThat(equipment.findById(etch).orElseThrow().status()).isEqualTo(before);
    }

    @Test
    void measurementsAreNeverOverwritten() {
        String at = "ETCH-01," + DAY + "00:00:00Z,";
        Result first = measurements.write(batchId, CsvRows.of(CsvRows.MEASUREMENTS,
                at + "66.20,1.9", at + "66.2,1.900", at + "66.3,1.9", "NOPE-1," + DAY + "00:00:00Z,1,1"));
        assertThat(first.accepted()).isEqualTo(1);
        assertThat(first.duplicates()).isEqualTo(1);
        assertRejected(first, "4 MEASUREMENT_CONFLICT", "5 UNKNOWN_EQUIPMENT");

        Result second = measurements.write(batchId, CsvRows.of(CsvRows.MEASUREMENTS, at + "66.200,1.9", at + "99,1.9"));
        assertThat(second.duplicates()).isEqualTo(1);
        assertRejected(second, "3 MEASUREMENT_CONFLICT");
        assertThat(jdbc.sql("SELECT temperature_c FROM measurements WHERE equipment_id = :etch AND recorded_at = '2020-01-05Z'")
                .param("etch", etch).query(String.class).list()).containsExactly("66.20");
    }

    @Test
    void lotRuns() {
        String times = DAY + "08:00:00Z," + DAY + "09:00:00Z,";
        String step1 = "LOT-T-1,PMIC-A1,500,1,ETCH-01," + times;
        Result first = lots.write(batchId, CsvRows.of(CsvRows.LOTS, step1 + "500,490", step1 + "500,490", step1 + "500,491",
                "LOT-T-1,PMIC-A1,400,2,ETCH-01," + times + "500,490",
                "LOT-T-1,NOPE,500,2,ETCH-01," + times + "500,490",
                "LOT-T-1,PMIC-A1,500,2,NOPE-1," + times + "500,490"));
        assertThat(first.accepted()).isEqualTo(1);
        assertThat(first.duplicates()).isEqualTo(1);
        assertRejected(first, "4 LOT_RUN_CONFLICT", "5 LOT_CONFLICT", "6 UNKNOWN_PRODUCT", "7 UNKNOWN_EQUIPMENT");

        Result second = lots.write(batchId, CsvRows.of(CsvRows.LOTS, step1 + "500,490",
                "LOT-T-1,PMIC-A1,500,2,CMP-01," + times + "490,480"));
        assertThat(second.duplicates()).isEqualTo(1);
        assertThat(second.accepted()).isEqualTo(1);
    }

    /** Many rows go to PostgreSQL as one statement, which treats parameter types differently. */
    @Test
    void filesWithManyRows() {
        int n = 1500;
        String[] readings = new String[n];
        String[] statuses = new String[n];
        String[] runs = new String[n];
        for (int i = 0; i < n; i++) {
            java.time.Instant at = java.time.Instant.parse(DAY + "00:00:00Z").plusSeconds(60L * i);
            readings[i] = "ETCH-01," + at + "," + i % 100 + ".5,1.25";
            statuses[i] = "M" + i + ",ETCH-01,STATUS_CHANGED," + at + "," + (i % 2 == 0 ? "RUNNING" : "IDLE") + ",";
            runs[i] = "LOT-M-" + i / 500 + ",PMIC-A1,500," + (i % 500 + 1) + ",ETCH-01," + at + "," + at.plusSeconds(30)
                    + ",500,490";
        }
        assertThat(measurements.write(batchId, CsvRows.of(CsvRows.MEASUREMENTS, readings)).accepted()).isEqualTo(n);
        assertThat(importEvents(statuses).accepted()).isEqualTo(n);
        assertThat(lots.write(batchId, CsvRows.of(CsvRows.LOTS, runs)).accepted()).isEqualTo(n);
        for (String table : List.of("measurements", "equipment_events", "lot_equipment_runs")) {
            assertThat(jdbc.sql("SELECT count(*) FROM " + table + " WHERE import_batch_id = :id").param("id", batchId)
                    .query(Integer.class).single()).as(table).isEqualTo(n);
        }
        assertThat(measurements.write(batchId, CsvRows.of(CsvRows.MEASUREMENTS, readings)).duplicates()).isEqualTo(n);
        assertThat(importEvents(statuses).duplicates()).isEqualTo(n);
        assertThat(lots.write(batchId, CsvRows.of(CsvRows.LOTS, runs)).duplicates()).isEqualTo(n);
    }
}
