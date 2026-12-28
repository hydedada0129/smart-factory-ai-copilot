/*
 * Responsibility: reads sensor measurements of one machine.
 */
package com.smartfactory.measurement;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.smartfactory.common.FactoryCalendar.Period;

@Repository
public class MeasurementRepository {

    public record Point(Instant at, BigDecimal temperatureC, BigDecimal vibrationMmS) {
    }

    private final JdbcClient jdbc;

    public MeasurementRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Oldest first, at most {@code limit} rows. */
    public List<Point> find(long equipmentId, Period range, int limit) {
        return jdbc.sql("""
                SELECT recorded_at, temperature_c, vibration_mm_s FROM measurements
                WHERE equipment_id = :id AND recorded_at >= :start AND recorded_at < :end
                ORDER BY recorded_at LIMIT :limit
                """)
                .param("id", equipmentId)
                .param("start", range.sqlStart())
                .param("end", range.sqlEnd())
                .param("limit", limit)
                .query((rs, i) -> new Point(rs.getTimestamp("recorded_at").toInstant(),
                        rs.getBigDecimal("temperature_c"), rs.getBigDecimal("vibration_mm_s")))
                .list();
    }
}
