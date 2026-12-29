/*
 * Responsibility: /api/dashboard endpoints.
 */
package com.smartfactory.dashboard;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.smartfactory.dashboard.DashboardService.AlarmPareto;
import com.smartfactory.dashboard.DashboardService.YieldTrend;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardService service;

    public DashboardController(DashboardService service) {
        this.service = service;
    }

    @GetMapping("/alarm-pareto")
    public AlarmPareto alarmPareto(
            @RequestParam(defaultValue = "CODE") ParetoGroup groupBy,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        return service.alarmPareto(groupBy, from, to);
    }

    @GetMapping("/yield-trend")
    public YieldTrend yieldTrend(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        return service.yieldTrend(from, to);
    }
}
