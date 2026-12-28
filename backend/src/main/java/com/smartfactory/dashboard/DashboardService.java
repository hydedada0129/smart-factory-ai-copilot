/*
 * Responsibility: turns aggregate counts into dashboard figures.
 */
package com.smartfactory.dashboard;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.smartfactory.common.FactoryCalendar;
import com.smartfactory.common.FactoryCalendar.Period;
import com.smartfactory.dashboard.DashboardRepository.AlarmCount;

@Service
public class DashboardService {

    public record ParetoItem(String key, String label, long count, BigDecimal cumulativePercent) {
    }

    public record AlarmPareto(LocalDate from, LocalDate to, String timeZone, ParetoGroup groupBy, long total,
                              List<ParetoItem> items) {
    }

    private final DashboardRepository repository;
    private final FactoryCalendar calendar;

    public DashboardService(DashboardRepository repository, FactoryCalendar calendar) {
        this.repository = repository;
        this.calendar = calendar;
    }

    public AlarmPareto alarmPareto(ParetoGroup group, LocalDate from, LocalDate to) {
        Period range = calendar.period(from, to);
        List<AlarmCount> counts = repository.countAlarms(group, range);
        long total = counts.stream().mapToLong(AlarmCount::count).sum();
        List<ParetoItem> items = new ArrayList<>();
        long running = 0;
        for (AlarmCount c : counts) {
            // From the running count, not from rounded percentages, so the last one is exactly 100.
            running += c.count();
            items.add(new ParetoItem(c.key(), c.label(), c.count(), percent(running, total)));
        }
        return new AlarmPareto(range.from(), range.to(), calendar.zone().getId(), group, total, items);
    }

    private static BigDecimal percent(long part, long total) {
        return BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }
}
