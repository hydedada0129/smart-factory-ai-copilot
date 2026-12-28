/*
 * Responsibility: aggregate queries for the dashboard.
 */
package com.smartfactory.dashboard;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.smartfactory.common.FactoryCalendar.Period;

@Repository
public class DashboardRepository {

    public record AlarmCount(String key, String label, long count) {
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
}
