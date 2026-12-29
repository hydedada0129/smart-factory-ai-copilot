/*
 * Responsibility: aggregate queries for the dashboard.
 */
package com.smartfactory.dashboard;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.smartfactory.common.FactoryCalendar.Period;

@Repository
public class DashboardRepository {

    public record AlarmCount(String key, String label, long count) {
    }

    public record DayUnits(LocalDate date, int runs, long unitsTotal, long unitsPassed) {
    }

    private final JdbcClient jdbc;

    public DashboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Most alarms first; equal counts are ordered by code so the answer is always the same. */
    public List<AlarmCount> countAlarms(ParetoGroup group, Period raisedIn) {
        String sql = switch (group) {
            case CODE -> """
                    SELECT c.code AS key, c.name AS label, count(*) AS alarms
                    FROM alarms a JOIN alarm_codes c ON c.id = a.alarm_code_id
                    WHERE a.raised_at >= :start AND a.raised_at < :end
                    GROUP BY c.code, c.name ORDER BY alarms DESC, c.code
                    """;
            case EQUIPMENT -> """
                    SELECT e.equipment_code AS key, e.name AS label, count(*) AS alarms
                    FROM alarms a JOIN equipment e ON e.id = a.equipment_id
                    WHERE a.raised_at >= :start AND a.raised_at < :end
                    GROUP BY e.equipment_code, e.name ORDER BY alarms DESC, e.equipment_code
                    """;
        };
        return jdbc.sql(sql)
                .param("start", raisedIn.sqlStart())
                .param("end", raisedIn.sqlEnd())
                .query((rs, i) -> new AlarmCount(rs.getString("key"), rs.getString("label"), rs.getLong("alarms")))
                .list();
    }

    /** Only days with at least one finished run, oldest first. A run counts on the factory day it ended. */
    public List<DayUnits> unitsPerDay(Period endedIn, ZoneId zone) {
        return jdbc.sql("""
                SELECT CAST(ended_at AT TIME ZONE :zone AS date) AS day, count(*) AS runs,
                       sum(units_total) AS units_total, sum(units_passed) AS units_passed
                FROM lot_equipment_runs WHERE ended_at >= :start AND ended_at < :end
                GROUP BY day ORDER BY day
                """)
                .param("zone", zone.getId())
                .param("start", endedIn.sqlStart())
                .param("end", endedIn.sqlEnd())
                .query((rs, i) -> new DayUnits(rs.getObject("day", LocalDate.class), rs.getInt("runs"),
                        rs.getLong("units_total"), rs.getLong("units_passed")))
                .list();
    }
}
