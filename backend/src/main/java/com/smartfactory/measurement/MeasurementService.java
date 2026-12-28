/*
 * Responsibility: the sensor trend of one machine together with its alarm limits. Refuses a range with too
 * many points instead of silently leaving some out.
 */
package com.smartfactory.measurement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.smartfactory.common.FactoryCalendar;
import com.smartfactory.common.FactoryCalendar.Period;
import com.smartfactory.common.error.ApiException;
import com.smartfactory.equipment.Equipment;
import com.smartfactory.equipment.EquipmentService;
import com.smartfactory.measurement.MeasurementRepository.Point;

@Service
public class MeasurementService {

    /** Hourly data for the longest range is about 2,200 points. */
    static final int MAX_POINTS = 5_000;

    public record Trend(long equipmentId, String equipmentCode, LocalDate from, LocalDate to, String timeZone,
                        BigDecimal temperatureMax, BigDecimal vibrationMax, List<Point> points) {
    }

    private final MeasurementRepository repository;
    private final EquipmentService equipment;
    private final FactoryCalendar calendar;

    public MeasurementService(MeasurementRepository repository, EquipmentService equipment, FactoryCalendar calendar) {
        this.repository = repository;
        this.equipment = equipment;
        this.calendar = calendar;
    }

    public Trend trend(long equipmentId, LocalDate from, LocalDate to) {
        Period range = calendar.period(from, to);
        Equipment machine = equipment.require(equipmentId);
        List<Point> points = repository.find(equipmentId, range, MAX_POINTS + 1);
        if (points.size() > MAX_POINTS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOO_MANY_POINTS",
                    "More than " + MAX_POINTS + " measurements in this range; choose fewer days");
        }
        return new Trend(equipmentId, machine.code(), range.from(), range.to(), calendar.zone().getId(),
                machine.temperatureMax(), machine.vibrationMax(), points);
    }
}
