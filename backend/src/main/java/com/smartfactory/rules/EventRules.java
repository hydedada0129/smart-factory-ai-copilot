/*
 * Responsibility: decides whether a machine event is new, a harmless resend, or a conflicting reuse
 * of an event ID. Pure functions, no database. See docs/data-rules.md.
 */
package com.smartfactory.rules;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

public final class EventRules {

    private EventRules() {
    }

    /** {@code storedHash} is null when this machine has not sent this event ID before. */
    public static RowOutcome classify(String storedHash, String newHash) {
        if (storedHash == null) {
            return RowOutcome.ACCEPT;
        }
        return storedHash.equals(newHash) ? RowOutcome.DUPLICATE : RowOutcome.CONFLICT;
    }

    /**
     * Fingerprint of an event's content. Takes an Instant, so 08:00+08:00 and 00:00Z are the same event.
     *
     * @param value the new status or the alarm code
     */
    public static String payloadHash(String eventType, Instant occurredAt, String value) {
        String content = eventType + '|' + occurredAt + '|' + value;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
