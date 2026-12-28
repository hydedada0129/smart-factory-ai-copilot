/*
 * Responsibility: search conditions for alarms. A null field means "any".
 */
package com.smartfactory.alarm;

import com.smartfactory.common.FactoryCalendar.Period;

public record AlarmFilter(Long equipmentId, AlarmStatus status, Severity severity, Period raisedIn) {
}
