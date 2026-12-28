/*
 * Responsibility: the import batch states and the only allowed changes between them.
 * POST /api/imports is synchronous, so its response always carries a final state. See docs/data-rules.md.
 */
package com.smartfactory.rules;

import java.time.Duration;
import java.time.Instant;

public enum ImportStatus {
    PROCESSING,
    COMPLETED,
    COMPLETED_WITH_REJECTIONS,
    FAILED;

    /** Longer than any request can run; an older PROCESSING batch belongs to a backend that stopped. */
    public static final Duration ABANDONED_AFTER = Duration.ofMinutes(5);

    public boolean isFinal() {
        return this != PROCESSING;
    }

    public boolean canBecome(ImportStatus next) {
        return this == PROCESSING && next.isFinal();
    }

    /** True if the same file may not be imported while a batch in this state exists. */
    public boolean blocksSameFile() {
        return this != FAILED;
    }

    public boolean isAbandoned(Instant createdAt, Instant now) {
        return this == PROCESSING && createdAt.plus(ABANDONED_AFTER).isBefore(now);
    }
}
