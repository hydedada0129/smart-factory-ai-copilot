/*
 * Responsibility: machine lookups, including "not found", shared by every feature about one machine.
 */
package com.smartfactory.equipment;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;

import com.smartfactory.common.FactoryCalendar;
import com.smartfactory.common.FactoryCalendar.Period;
import com.smartfactory.common.error.ApiException;

@Service
public class EquipmentService {

    public record StatusHistory(long equipmentId, String equipmentCode, LocalDate from, LocalDate to, String timeZone,
                                List<StatusPeriod> periods) {
    }

    private final EquipmentRepository repository;
    private final FactoryCalendar calendar;

    public EquipmentService(EquipmentRepository repository, FactoryCalendar calendar) {
        this.repository = repository;
        this.calendar = calendar;
    }

    public List<Equipment> list() {
        return repository.findAll();
    }

    public Equipment require(long id) {
        return repository.findById(id).orElseThrow(() -> ApiException.notFound("Equipment", id));
    }

    public StatusHistory statusHistory(long id, LocalDate from, LocalDate to) {
        Period range = calendar.period(from, to);
        Equipment equipment = require(id);
        return new StatusHistory(id, equipment.code(), range.from(), range.to(), calendar.zone().getId(),
                repository.statusPeriods(id, range));
    }
}
