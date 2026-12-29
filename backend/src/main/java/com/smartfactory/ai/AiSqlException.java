/*
 * Responsibility: says why a proposed query was not answered. Messages are safe to show to the user and to send
 * back to the AI: they never contain text from the database.
 */
package com.smartfactory.ai;

public class AiSqlException extends RuntimeException {

    public enum Reason {
        /** The query uses something that is not allowed. */
        NOT_ALLOWED,
        /** The query is allowed but wrong, for example an unknown column. */
        INVALID,
        /** The query took too long or produced too much. */
        TOO_LARGE,
        /** The database could not be reached. */
        UNAVAILABLE
    }

    private final Reason reason;

    public AiSqlException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
