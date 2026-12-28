/*
 * Responsibility: looks up the database ids behind the codes used in CSV files.
 */
package com.smartfactory.imports;

import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class FactoryCatalog {

    private record Entry(String code, long id) {
    }

    private final JdbcClient jdbc;

    public FactoryCatalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Long> equipment() {
        return ids("SELECT equipment_code AS code, id FROM equipment");
    }

    public Map<String, Long> alarmCodes() {
        return ids("SELECT code, id FROM alarm_codes");
    }

    public Map<String, Long> products() {
        return ids("SELECT product_code AS code, id FROM products");
    }

    private Map<String, Long> ids(String sql) {
        return jdbc.sql(sql).query((rs, i) -> new Entry(rs.getString("code"), rs.getLong("id"))).list().stream()
                .collect(Collectors.toMap(Entry::code, Entry::id));
    }
}
