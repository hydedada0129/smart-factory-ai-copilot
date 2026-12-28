/*
 * Responsibility: one import as shown in the history list.
 */
package com.smartfactory.imports;

import java.time.Instant;

import com.smartfactory.rules.ImportStatus;

public record ImportBatch(long id, ImportType type, String fileName, ImportStatus status, String submittedBy,
                          int totalRows, int acceptedRows, int duplicateRows, int rejectedRows, String errorCode,
                          String errorMessage, Instant createdAt, Instant finishedAt) {
}
