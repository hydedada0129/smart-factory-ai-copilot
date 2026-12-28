/*
 * Responsibility: test helper: turns CSV text into rows as the data-service would return them.
 */
package com.smartfactory.imports;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.smartfactory.imports.CleanedFile.Row;

final class CsvRows {

    static final String MEASUREMENTS = "equipment_code,recorded_at,temperature_c,vibration_mm_s";
    static final String EVENTS = "event_id,equipment_code,event_type,occurred_at,status,alarm_code";
    static final String LOTS =
            "lot_code,product_code,quantity,step_no,equipment_code,started_at,ended_at,units_total,units_passed";

    private CsvRows() {
    }

    static List<Row> of(String header, String... lines) {
        String[] columns = header.split(",");
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String[] cells = lines[i].split(",", -1);
            Map<String, String> values = new LinkedHashMap<>();
            for (int c = 0; c < columns.length; c++) {
                values.put(columns[c], cells[c]);
            }
            rows.add(new Row(i + 2, values, values));
        }
        return rows;
    }

    static CleanedFile file(String header, String... lines) {
        List<Row> rows = of(header, lines);
        return new CleanedFile(rows.size(), rows, List.of());
    }
}
