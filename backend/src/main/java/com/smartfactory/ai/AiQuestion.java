/* Responsibility: one line of the question history. It holds the query and its outcome, never the result. */
package com.smartfactory.ai;

import java.time.Instant;

public record AiQuestion(long id, Instant askedAt, String askedBy, String question, Outcome outcome, String sql,
                         Integer rowCount, int durationMs, String model) {

    public enum Outcome {
        ANSWERED,
        /** The AI said that the data cannot answer it. */
        NOT_ANSWERABLE,
        /** The proposed queries were refused or did not work. */
        REFUSED,
        /** The AI or the database was not available. */
        FAILED
    }
}
