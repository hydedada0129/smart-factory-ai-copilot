/*
 * Responsibility: executable version of docs/data-rules.md for the rules that need no database.
 */
package com.smartfactory.rules;

import static com.smartfactory.rules.RowOutcome.ACCEPT;
import static com.smartfactory.rules.RowOutcome.CONFLICT;
import static com.smartfactory.rules.RowOutcome.DUPLICATE;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.smartfactory.rules.AlarmTimeline.Period;
import com.smartfactory.rules.MeasurementRules.Reading;

class DataRulesTest {

    private static Instant at(String time) {
        return Instant.parse("2026-01-05T" + time + ":00Z");
    }

    @Nested
    class Events {

        private final String stored = EventRules.payloadHash("ALARM_RAISED", at("10:00"), "VIB_HIGH");

        @Test
        void newEventIdIsAccepted() {
            assertThat(EventRules.classify(null, stored)).isEqualTo(ACCEPT);
        }

        @Test
        void resendIsADuplicateEvenWithAnotherOffset() {
            Instant sameMoment = OffsetDateTime.parse("2026-01-05T18:00:00+08:00").toInstant();
            assertThat(EventRules.classify(stored, EventRules.payloadHash("ALARM_RAISED", sameMoment, "VIB_HIGH")))
                    .isEqualTo(DUPLICATE);
        }

        @Test
        void sameIdWithAnyOtherContentIsAConflict() {
            assertThat(List.of(
                    EventRules.payloadHash("ALARM_ENDED", at("10:00"), "VIB_HIGH"),
                    EventRules.payloadHash("ALARM_RAISED", at("10:01"), "VIB_HIGH"),
                    EventRules.payloadHash("ALARM_RAISED", at("10:00"), "TEMP_HIGH")))
                    .allSatisfy(hash -> assertThat(EventRules.classify(stored, hash)).isEqualTo(CONFLICT));
        }
    }

    @Nested
    class Measurements {

        private final Reading stored = reading("66.20", "1.910");

        private static Reading reading(String temperature, String vibration) {
            return new Reading(new BigDecimal(temperature), new BigDecimal(vibration));
        }

        @Test
        void newTimeIsAccepted() {
            assertThat(MeasurementRules.classify(null, stored)).isEqualTo(ACCEPT);
        }

        @Test
        void sameValuesAreADuplicateHoweverTheyAreWritten() {
            assertThat(MeasurementRules.classify(stored, reading("66.2", "1.91"))).isEqualTo(DUPLICATE);
        }

        @Test
        void anyDifferentValueIsAConflict() {
            assertThat(MeasurementRules.classify(stored, reading("66.21", "1.910"))).isEqualTo(CONFLICT);
            assertThat(MeasurementRules.classify(stored, reading("66.20", "1.911"))).isEqualTo(CONFLICT);
        }
    }

    @Nested
    class Alarms {

        private final AlarmTimeline ended = new AlarmTimeline(List.of(new Period(1, at("10:00"), at("11:00"))));
        private final AlarmTimeline active = new AlarmTimeline(List.of(new Period(1, at("10:00"), null)));

        @Test
        void cannotBeRaisedAgainWhileActive() {
            assertThat(active.canRaise(at("12:00"), null)).isFalse();
        }

        @Test
        void canBeRaisedAgainOnceEnded() {
            assertThat(ended.canRaise(at("11:00"), null)).isTrue();
            assertThat(ended.canRaise(at("12:00"), null)).isTrue();
        }

        @Test
        void lateRaiseInsideAnEndedAlarmIsRefused() {
            assertThat(ended.canRaise(at("10:30"), at("10:40"))).isFalse();
            assertThat(ended.canRaise(at("10:00"), at("10:00"))).isFalse();
        }

        @Test
        void lateRaiseWithAKnownEndFitsBeforeAnActiveAlarm() {
            assertThat(active.canRaise(at("08:00"), at("08:30"))).isTrue();
        }

        @Test
        void lateRaiseWithoutAnEndIsRefusedBeforeALaterAlarm() {
            assertThat(active.canRaise(at("08:00"), null)).isFalse();
            assertThat(ended.canRaise(at("08:00"), null)).isFalse();
        }

        @Test
        void endBelongsToTheAlarmThatWasActiveThen() {
            assertThat(active.activeAt(at("10:20"))).map(Period::alarmId).contains(1L);
            assertThat(active.activeAt(at("09:00"))).isEmpty();
            assertThat(ended.activeAt(at("12:00"))).isEmpty();
        }
    }

    @Nested
    class Imports {

        @Test
        void processingCanOnlyFinishAndFinalStatesNeverChange() {
            for (ImportStatus from : ImportStatus.values()) {
                for (ImportStatus to : ImportStatus.values()) {
                    assertThat(from.canBecome(to)).as(from + " -> " + to)
                            .isEqualTo(from == ImportStatus.PROCESSING && to != ImportStatus.PROCESSING);
                }
            }
        }

        @Test
        void onlyAFailedFileMayBeUploadedAgain() {
            assertThat(ImportStatus.values()).filteredOn(s -> !s.blocksSameFile()).containsExactly(ImportStatus.FAILED);
        }

        @Test
        void onlyAnOldProcessingBatchIsAbandoned() {
            assertThat(ImportStatus.PROCESSING.isAbandoned(at("10:00"), at("10:05"))).isFalse();
            assertThat(ImportStatus.PROCESSING.isAbandoned(at("10:00"), at("10:06"))).isTrue();
            assertThat(ImportStatus.COMPLETED.isAbandoned(at("10:00"), at("23:00"))).isFalse();
        }
    }
}
