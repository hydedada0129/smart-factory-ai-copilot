/*
 * Responsibility: what people have done about an alarm. Whether the machine still has the problem is
 * separate: see conditionEndedAt.
 */
package com.smartfactory.alarm;

public enum AlarmStatus {
    RAISED,
    ACKNOWLEDGED,
    CLEARED
}
