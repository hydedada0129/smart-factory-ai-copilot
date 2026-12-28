/*
 * Responsibility: stores which lot ran on which machine. Creates a lot when it is first seen; later rows
 * must agree with it and may not change a step that is already recorded.
 */
package com.smartfactory.imports;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.smartfactory.imports.CleanedFile.Rejection;
import com.smartfactory.imports.CleanedFile.Row;

@Component
public class LotRunWriter implements RowWriter {

    private record Lot(long productId, int quantity) {
    }

    private record Key(String lotCode, int stepNo) {
    }

    private record Run(long equipmentId, Instant startedAt, Instant endedAt, int unitsTotal, int unitsPassed) {
    }

    private final FactoryCatalog catalog;
    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    public LotRunWriter(FactoryCatalog catalog, JdbcClient jdbc, JdbcTemplate batch) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.batch = batch;
    }

    @Override
    public ImportType type() {
        return ImportType.LOT_RUNS;
    }

    @Override
    public Result write(long batchId, List<Row> rows) {
        Map<String, Long> equipment = catalog.equipment();
        Map<String, Long> products = catalog.products();
        String[] codes = rows.stream().map(r -> r.text("lot_code")).distinct().toArray(String[]::new);
        Map<String, Lot> lots = storedLots(codes);
        Map<Key, Run> runs = storedRuns(codes);

        Map<String, Lot> newLots = new LinkedHashMap<>();
        Map<Key, Run> accepted = new LinkedHashMap<>();
        List<Rejection> rejected = new ArrayList<>();
        int duplicates = 0;
        for (Row row : rows) {
            Long equipmentId = equipment.get(row.text("equipment_code"));
            Long productId = products.get(row.text("product_code"));
            if (equipmentId == null) {
                rejected.add(row.reject("UNKNOWN_EQUIPMENT", "No machine " + row.text("equipment_code")));
                continue;
            }
            if (productId == null) {
                rejected.add(row.reject("UNKNOWN_PRODUCT", "No product " + row.text("product_code")));
                continue;
            }
            String code = row.text("lot_code");
            Lot lot = new Lot(productId, row.integer("quantity"));
            Lot known = lots.get(code);
            if (known != null && !known.equals(lot)) {
                rejected.add(row.reject("LOT_CONFLICT", "Lot " + code + " is recorded with another product or quantity"));
                continue;
            }
            Key key = new Key(code, row.integer("step_no"));
            Run run = new Run(equipmentId, row.time("started_at"), row.time("ended_at"),
                    row.integer("units_total"), row.integer("units_passed"));
            Run recorded = runs.get(key);
            if (recorded == null) {
                if (known == null) {
                    lots.put(code, lot);
                    newLots.put(code, lot);
                }
                runs.put(key, run);
                accepted.put(key, run);
            } else if (recorded.equals(run)) {
                duplicates++;
            } else {
                rejected.add(row.reject("LOT_RUN_CONFLICT", "Step " + key.stepNo() + " of lot " + code
                        + " is already recorded differently; the first one was kept"));
            }
        }
        insertLots(newLots);
        insertRuns(batchId, accepted, lotIds(codes));
        return new Result(accepted.size(), duplicates, rejected);
    }

    private Map<String, Lot> storedLots(String[] codes) {
        Map<String, Lot> found = new HashMap<>();
        jdbc.sql("SELECT lot_code, product_id, quantity FROM production_lots WHERE lot_code = ANY(:codes)")
                .param("codes", codes)
                .query(rs -> {
                    found.put(rs.getString("lot_code"), new Lot(rs.getLong("product_id"), rs.getInt("quantity")));
                });
        return found;
    }

    private Map<String, Long> lotIds(String[] codes) {
        Map<String, Long> found = new HashMap<>();
        jdbc.sql("SELECT lot_code, id FROM production_lots WHERE lot_code = ANY(:codes)")
                .param("codes", codes)
                .query(rs -> {
                    found.put(rs.getString("lot_code"), rs.getLong("id"));
                });
        return found;
    }

    private Map<Key, Run> storedRuns(String[] codes) {
        Map<Key, Run> found = new HashMap<>();
        jdbc.sql("""
                SELECT l.lot_code, r.step_no, r.equipment_id, r.started_at, r.ended_at, r.units_total, r.units_passed
                FROM lot_equipment_runs r JOIN production_lots l ON l.id = r.lot_id WHERE l.lot_code = ANY(:codes)
                """)
                .param("codes", codes)
                .query(rs -> {
                    found.put(new Key(rs.getString("lot_code"), rs.getInt("step_no")),
                            new Run(rs.getLong("equipment_id"), rs.getTimestamp("started_at").toInstant(),
                                    rs.getTimestamp("ended_at").toInstant(), rs.getInt("units_total"),
                                    rs.getInt("units_passed")));
                });
        return found;
    }

    private void insertLots(Map<String, Lot> lots) {
        batch.batchUpdate("INSERT INTO production_lots (lot_code, product_id, quantity) VALUES (?, ?, ?)",
                List.copyOf(lots.entrySet()), 1000, (ps, lot) -> {
                    ps.setString(1, lot.getKey());
                    ps.setLong(2, lot.getValue().productId());
                    ps.setInt(3, lot.getValue().quantity());
                });
    }

    private void insertRuns(long batchId, Map<Key, Run> runs, Map<String, Long> lotIds) {
        batch.batchUpdate("""
                INSERT INTO lot_equipment_runs (lot_id, step_no, equipment_id, started_at, ended_at, units_total,
                                                units_passed, import_batch_id)
                VALUES (?, ?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), ?, ?, ?)
                """, List.copyOf(runs.entrySet()), 1000, (ps, entry) -> {
            Run run = entry.getValue();
            ps.setLong(1, lotIds.get(entry.getKey().lotCode()));
            ps.setInt(2, entry.getKey().stepNo());
            ps.setLong(3, run.equipmentId());
            ps.setTimestamp(4, Timestamp.from(run.startedAt()));
            ps.setTimestamp(5, Timestamp.from(run.endedAt()));
            ps.setInt(6, run.unitsTotal());
            ps.setInt(7, run.unitsPassed());
            ps.setLong(8, batchId);
        });
    }
}
