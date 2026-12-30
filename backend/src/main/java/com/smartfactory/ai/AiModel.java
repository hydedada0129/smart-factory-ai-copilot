/* Responsibility: the only connection to an AI provider. Another provider needs one new implementation of this. */
package com.smartfactory.ai;

public interface AiModel {

    /** A query that did not work, and a safe explanation why. */
    record FailedAttempt(String sql, String problem) {
    }

    boolean isConfigured();

    /** The provider's name for the model, stored with every question. */
    String name();

    /**
     * Sends the question, never any factory data.
     *
     * @param failed the previous attempt at the same question, or null
     * @throws AiUnavailableException if there is no usable answer
     */
    AiProposal propose(String question, FailedAttempt failed);
}
