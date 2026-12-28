/*
 * Responsibility: applies machine events in the order they happened, whatever their order in the file:
 * status changes go into the history, alarms are raised and ended. See docs/data-rules.md, section 1.
 */
package com.smartfactory.imports;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.smartfactory.imports.CleanedFile.Rejection;
import com.smartfactory.imports.CleanedFile.Row;
import com.smartfactory.imports.EventRepository.AlarmKey;
import com.smartfactory.imports.EventRepository.EventKey;
import com.smartfactory.imports.EventRepository.NewAlarm;
import com.smartfactory.imports.EventRepository.NewEvent;
import com.smartfactory.imports.EventRepository.NewStatus;
import com.smartfactory.rules.AlarmTimeline;
import com.smartfactory.rules.AlarmTimeline.Period;
import com.smartfactory.rules.EventRules;

@Component
public class EventWriter implements RowWriter {

    private static final String STATUS_CHANGED = "STATUS_CHANGED";
    private static final String ALARM_RAISED = "ALARM_RAISED";
    private static final String ALARM_ENDED = "ALARM_ENDED";

    /** {@code alarm} is null for a status change. */
    private record Event(Row row, EventKey key, String type, Instant at, String hash, AlarmKey alarm) {
    }

    private final FactoryCatalog catalog;
    private final EventRepository repository;

    public EventWriter(FactoryCatalog catalog, EventRepository repository) {
        this.catalog = catalog;
        this.repository = repository;
    }

    @Override
    public ImportType type() {
        return ImportType.EQUIPMENT_EVENTS;
    }

    @Override
    public Result write(long batchId, List<Row> rows) {
        List<Rejection> rejected = new ArrayList<>();
        List<Event> known = resolve(rows, rejected);

        // 1. Resent and conflicting event IDs, in file order: the first row with an ID counts.
        Map<EventKey, String> storedHashes = repository.payloadHashes(known.stream().map(Event::key).toList());
        Map<EventKey, Event> firstInFile = new HashMap<>();
        List<Event> fresh = new ArrayList<>();
        List<Event> resentInFile = new ArrayList<>();
        int duplicates = 0;
        for (Event event : known) {
            Event first = firstInFile.get(event.key());
            switch (EventRules.classify(first != null ? first.hash() : storedHashes.get(event.key()), event.hash())) {
                case ACCEPT -> {
                    firstInFile.put(event.key(), event);
                    fresh.add(event);
                }
                case DUPLICATE -> {
                    if (first != null) {
                        resentInFile.add(event);
                    } else {
                        duplicates++;
                    }
                }
                case CONFLICT -> rejected.add(event.row().reject("EVENT_ID_CONFLICT",
                        "This machine already used the event ID " + event.key().eventId() + " for another event"));
            }
        }

        // 2. Everything new, in the order it happened.
        fresh.sort(Comparator.comparing(Event::at).thenComparing(e -> e.row().rowNumber()));
        Changes changes = new Changes(fresh);
        fresh.forEach(changes::apply);
        rejected.addAll(changes.rejections.values());

        // 3. A repeat of a row that was refused is refused as well, not counted as already stored.
        for (Event event : resentInFile) {
            Rejection original = changes.rejections.get(event.key());
            if (original == null) {
                duplicates++;
            } else {
                rejected.add(event.row().reject(original.reason(), original.message()));
            }
        }
        changes.save(batchId);
        return new Result(changes.events.size(), duplicates, rejected);
    }

    private List<Event> resolve(List<Row> rows, List<Rejection> rejected) {
        Map<String, Long> equipment = catalog.equipment();
        Map<String, Long> alarmCodes = catalog.alarmCodes();
        List<Event> events = new ArrayList<>();
        for (Row row : rows) {
            Long equipmentId = equipment.get(row.text("equipment_code"));
            if (equipmentId == null) {
                rejected.add(row.reject("UNKNOWN_EQUIPMENT", "No machine " + row.text("equipment_code")));
                continue;
            }
            String type = row.text("event_type");
            boolean isStatus = STATUS_CHANGED.equals(type);
            String value = row.text(isStatus ? "status" : "alarm_code");
            if (!isStatus && !alarmCodes.containsKey(value)) {
                rejected.add(row.reject("UNKNOWN_ALARM_CODE", "No alarm code " + value));
                continue;
            }
            Instant at = row.time("occurred_at");
            events.add(new Event(row, new EventKey(equipmentId, row.text("event_id")), type, at,
                    EventRules.payloadHash(type, at, value),
                    isStatus ? null : new AlarmKey(equipmentId, alarmCodes.get(value))));
        }
        return events;
    }

    /** Collects what one file changes. Alarms created by this file have negative ids until they are stored. */
    private final class Changes {

        private final Map<AlarmKey, List<Period>> alarms;
        private final Map<EventKey, Event> endOfRaise = new HashMap<>();
        private final Set<EventKey> endsUsed = new HashSet<>();
        private final Map<EventKey, Rejection> rejections = new HashMap<>();
        private final List<NewEvent> events = new ArrayList<>();
        private final List<NewStatus> statuses = new ArrayList<>();
        private final List<NewAlarm> newAlarms = new ArrayList<>();
        private final Map<Long, Instant> endedAlarms = new HashMap<>();

        private Changes(List<Event> inOrder) {
            List<Event> alarmEvents = inOrder.stream().filter(e -> e.alarm() != null).toList();
            this.alarms = repository.alarms(alarmEvents.stream().map(e -> e.key().equipmentId()).distinct().toList());
            // A raise directly followed by an end of the same alarm belong together.
            Map<AlarmKey, Event> previous = new HashMap<>();
            for (Event event : alarmEvents) {
                Event before = previous.put(event.alarm(), event);
                if (before != null && ALARM_RAISED.equals(before.type()) && ALARM_ENDED.equals(event.type())) {
                    endOfRaise.put(before.key(), event);
                }
            }
        }

        private void apply(Event event) {
            switch (event.type()) {
                case STATUS_CHANGED -> {
                    statuses.add(new NewStatus(event.key(), event.row().text("status"), event.at()));
                    accept(event);
                }
                case ALARM_RAISED -> raise(event);
                case ALARM_ENDED -> end(event);
                default -> throw new IllegalStateException("Unexpected event type from the data-service");
            }
        }

        private void raise(Event event) {
            List<Period> periods = alarms.computeIfAbsent(event.alarm(), k -> new ArrayList<>());
            Event end = endOfRaise.get(event.key());
            Instant endedAt = end == null ? null : end.at();
            if (!new AlarmTimeline(periods).canRaise(event.at(), endedAt)) {
                reject(event, "ALARM_ALREADY_ACTIVE", "This alarm overlaps one already recorded on this machine");
                return;
            }
            newAlarms.add(new NewAlarm(event.key(), event.alarm(), event.at(), endedAt));
            periods.add(new Period(-newAlarms.size(), event.at(), endedAt));
            if (end != null) {
                endsUsed.add(end.key());
            }
            accept(event);
        }

        private void end(Event event) {
            if (!endsUsed.contains(event.key())) {
                List<Period> periods = alarms.getOrDefault(event.alarm(), List.of());
                Optional<Period> active = new AlarmTimeline(periods).activeAt(event.at());
                if (active.isEmpty()) {
                    reject(event, "NO_ACTIVE_ALARM", "This alarm was not active on this machine at that time");
                    return;
                }
                Period ended = active.get();
                periods.set(periods.indexOf(ended), new Period(ended.alarmId(), ended.raisedAt(), event.at()));
                if (ended.alarmId() < 0) {
                    int index = (int) -ended.alarmId() - 1;
                    NewAlarm alarm = newAlarms.get(index);
                    newAlarms.set(index, new NewAlarm(alarm.event(), alarm.alarm(), alarm.raisedAt(), event.at()));
                } else {
                    endedAlarms.put(ended.alarmId(), event.at());
                }
            }
            accept(event);
        }

        private void accept(Event event) {
            events.add(new NewEvent(event.key(), event.type(), event.hash(), event.at()));
        }

        private void reject(Event event, String reason, String message) {
            rejections.put(event.key(), event.row().reject(reason, message));
        }

        private void save(long batchId) {
            Map<EventKey, Long> ids = repository.insertEvents(batchId, events);
            repository.insertStatuses(statuses, ids);
            repository.endAlarms(endedAlarms);
            repository.insertAlarms(newAlarms, ids);
        }
    }
}
