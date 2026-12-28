/*
 * Responsibility: what happens to one imported row whose key already exists. See docs/data-rules.md.
 */
package com.smartfactory.rules;

public enum RowOutcome {
    /** The key is new: store the row. */
    ACCEPT,
    /** Same key, same content (a resend): store nothing, count it as a duplicate. */
    DUPLICATE,
    /** Same key, different content: keep the stored row, reject this one with a reason. */
    CONFLICT
}
