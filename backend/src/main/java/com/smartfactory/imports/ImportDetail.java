/*
 * Responsibility: one import with its rejected rows and timeline, as returned after an upload.
 */
package com.smartfactory.imports;

import java.util.List;

/** {@code rejections} holds at most the first 100; {@code rejectionSummary} counts all of them. */
public record ImportDetail(ImportBatch batch, List<ReasonCount> rejectionSummary,
                           List<CleanedFile.Rejection> rejections, List<ImportRecorder.Event> timeline) {

    public record ReasonCount(String reason, long count) {
    }
}
