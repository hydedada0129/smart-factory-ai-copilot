/*
 * Responsibility: the alarm lifecycle RAISED -> ACKNOWLEDGED -> CLEARED. Every change is audited in the
 * same transaction, so there is never one without the other.
 */
package com.smartfactory.alarm;

import java.time.LocalDate;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartfactory.audit.AuditLog;
import com.smartfactory.audit.AuditLog.Outcome;
import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.FactoryCalendar;
import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;
import com.smartfactory.common.error.ApiException;

@Service
public class AlarmService {

    static final int MAX_NOTE_LENGTH = 500;

    private final AlarmRepository repository;
    private final FactoryCalendar calendar;
    private final AuditLog audit;

    public AlarmService(AlarmRepository repository, FactoryCalendar calendar, AuditLog audit) {
        this.repository = repository;
        this.calendar = calendar;
        this.audit = audit;
    }

    /** Without dates it searches all time, so an old alarm that is still open is never hidden. */
    @Transactional(readOnly = true)
    public Page<Alarm> search(Long equipmentId, AlarmStatus status, Severity severity, LocalDate from, LocalDate to,
                              PageRequest page) {
        AlarmFilter filter = new AlarmFilter(equipmentId, status, severity,
                from == null && to == null ? null : calendar.period(from, to));
        return Page.of(repository.page(filter, page), page, repository.count(filter));
    }

    @Transactional
    public Alarm acknowledge(long id, CurrentUser user, String ip) {
        if (!repository.acknowledge(id, user.id())) {
            throw conflict("ALARM_NOT_RAISED", "Only a RAISED alarm can be acknowledged; this one is "
                    + require(id).status());
        }
        return audited("ALARM_ACKNOWLEDGED", id, user, ip);
    }

    @Transactional
    public Alarm clear(long id, String note, CurrentUser user, String ip) {
        String cleaned = clean(note);
        if (!repository.clear(id, user.id(), cleaned)) {
            Alarm alarm = require(id);
            throw alarm.status() == AlarmStatus.ACKNOWLEDGED
                    ? conflict("ALARM_CONDITION_ACTIVE", "The machine still reports this problem")
                    : conflict("ALARM_NOT_ACKNOWLEDGED", "Only an ACKNOWLEDGED alarm can be cleared; this one is "
                            + alarm.status());
        }
        return audited("ALARM_CLEARED", id, user, ip);
    }

    private Alarm audited(String action, long id, CurrentUser user, String ip) {
        audit.record(user.id(), action, "ALARM", Long.toString(id), Outcome.SUCCESS, ip, Map.of());
        return require(id);
    }

    private Alarm require(long id) {
        return repository.findById(id).orElseThrow(() -> ApiException.notFound("Alarm", id));
    }

    private static String clean(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String trimmed = note.strip();
        // PostgreSQL cannot store the NUL character in text.
        if (trimmed.length() > MAX_NOTE_LENGTH || trimmed.indexOf('\0') >= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_NOTE",
                    "note must be plain text of at most " + MAX_NOTE_LENGTH + " characters");
        }
        return trimmed;
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }
}
