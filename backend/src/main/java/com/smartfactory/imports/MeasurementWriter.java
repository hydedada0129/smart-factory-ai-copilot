/*
 * Responsibility: stores measurement rows. A second reading for the same machine and time is a duplicate if
 * equal and a conflict otherwise; stored values are never replaced.
 */
package com.smartfactory.imports;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.smartfactory.imports.CleanedFile.Rejection;
import com.smartfactory.imports.CleanedFile.Row;
import com.smartfactory.rules.MeasurementRules;
import com.smartfactory.rules.MeasurementRules.Reading;

@Component
public class MeasurementWriter implements RowWriter {

    private record Key(long equipmentId, Instant at) {
    }

    private record NewReading(Key key, Reading reading) {
    }

    private final FactoryCatalog catalog;
    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    public MeasurementWriter(FactoryCatalog catalog, JdbcClient jdbc, JdbcTemplate batch) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.batch = batch;
    }

    @Override
    public ImportType type() {
        return ImportType.MEASUREMENTS;
    }

    @Override
    public Result write(long batchId, List<Row> rows) {
        Map<String, Long> equipment = catalog.equipment();
        List<Rejection> rejected = new ArrayList<>();
        List<Row> known = new ArrayList<>();
        for (Row row : rows) {
            if (equipment.containsKey(row.text("equipment_code"))) {
                known.add(row);
            } else {
                rejected.add(row.reject("UNKNOWN_EQUIPMENT", "No machine " + row.text("equipment_code")));
            }
        }

        Map<Key, Reading> readings = stored(known, equipment);
        List<NewReading> accepted = new ArrayList<>();
        int duplicates = 0;
        for (Row row : known) {
            Key key = key(row, equipment);
            Reading incoming = new Reading(row.decimal("temperature_c"), row.decimal("vibration_mm_s"));
            switch (MeasurementRules.classify(readings.get(key), incoming)) {
                case ACCEPT -> {
                    readings.put(key, incoming);
                    accepted.add(new NewReading(key, incoming));
                }
                case DUPLICATE -> duplicates++;
                case CONFLICT -> rejected.add(row.reject("MEASUREMENT_CONFLICT",
                        "This machine already has different values for this time; the first ones were kept"));
            }
        }
        insert(batchId, accepted);
        return new Result(accepted.size(), duplicates, rejected);
    }

    private static Key key(Row row, Map<String, Long> equipment) {
        return new Key(equipment.get(row.text("equipment_code")), row.time("recorded_at"));
    }

    private Map<Key, Reading> stored(List<Row> rows, Map<String, Long> equipment) {
        Map<Key, Reading> found = new HashMap<>();
        jdbc.sql("""
                SELECT m.equipment_id, m.recorded_at, m.temperature_c, m.vibration_mm_s
                FROM unnest(CAST(:equipment AS bigint[]), CAST(:times AS timestamptz[])) AS k(equipment_id, recorded_at)
                JOIN measurements m USING (equipment_id, recorded_at)
                """)
                .param("equipment", rows.stream().map(r -> equipment.get(r.text("equipment_code"))).toArray(Long[]::new))
                .param("times", rows.stream().map(r -> r.text("recorded_at")).toArray(String[]::new))
                .query(rs -> {
                    BigDecimal temperature = rs.getBigDecimal("temperature_c");
                    found.put(new Key(rs.getLong("equipment_id"), rs.getTimestamp("recorded_at").toInstant()),
                            new Reading(temperature, rs.getBigDecimal("vibration_mm_s")));
                });
        return found;
    }

    private void insert(long batchId, List<NewReading> readings) {
        batch.batchUpdate("""
                INSERT INTO measurements (equipment_id, recorded_at, temperature_c, vibration_mm_s, import_batch_id)
                VALUES (?, CAST(? AS timestamptz), ?, ?, ?)
                """, readings, 1000, (ps, r) -> {
            ps.setLong(1, r.key().equipmentId());
            ps.setTimestamp(2, Timestamp.from(r.key().at()));
            ps.setBigDecimal(3, r.reading().temperatureC());
            ps.setBigDecimal(4, r.reading().vibrationMmS());
            ps.setLong(5, batchId);
        });
    }
}
