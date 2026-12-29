/*
 * Responsibility: turns aggregate counts into dashboard figures.
 */
package com.smartfactory.dashboard;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.smartfactory.common.FactoryCalendar;
import com.smartfactory.common.FactoryCalendar.Period;
import com.smartfactory.common.Yield;
import com.smartfactory.dashboard.DashboardRepository.AlarmCount;
import com.smartfactory.dashboard.DashboardRepository.DayUnits;

@Service
public class DashboardService {

    public record ParetoItem(String key, String label, long count, BigDecimal cumulativePercent) {
    }

    public record AlarmPareto(LocalDate from, LocalDate to, String timeZone, ParetoGroup groupBy, long total,
                              List<ParetoItem> items) {
    }

    /** {@code yieldPercent} is null on a day without finished runs. */
    public record YieldPoint(LocalDate date, int runs, long unitsTotal, long unitsPassed, BigDecimal yieldPercent) {
    }

    public record YieldTrend(LocalDate from, LocalDate to, String timeZone, long unitsTotal, long unitsPassed,
                             BigDecimal yieldPercent, List<YieldPoint> points) {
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

    /** One point for every day of the range, so a gap in production is visible in the chart. */
    public YieldTrend yieldTrend(LocalDate from, LocalDate to) {
        Period range = calendar.period(from, to);
        Map<LocalDate, DayUnits> byDay = repository.unitsPerDay(range, calendar.zone()).stream()
                .collect(Collectors.toMap(DayUnits::date, Function.identity()));
        List<YieldPoint> points = range.from().datesUntil(range.to().plusDays(1))
                .map(day -> byDay.getOrDefault(day, new DayUnits(day, 0, 0, 0)))
                .map(d -> new YieldPoint(d.date(), d.runs(), d.unitsTotal(), d.unitsPassed(),
                        Yield.percent(d.unitsPassed(), d.unitsTotal())))
                .toList();
        long total = points.stream().mapToLong(YieldPoint::unitsTotal).sum();
        long passed = points.stream().mapToLong(YieldPoint::unitsPassed).sum();
        return new YieldTrend(range.from(), range.to(), calendar.zone().getId(), total, passed,
                Yield.percent(passed, total), points);
    }

    private static BigDecimal percent(long part, long total) {
        return BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }
}
