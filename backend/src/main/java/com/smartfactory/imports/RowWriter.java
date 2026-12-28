/*
 * Responsibility: what each file type implements: apply docs/data-rules.md to the rows and store the
 * accepted ones. Called inside the import's transaction, one import at a time.
 */
package com.smartfactory.imports;

import java.util.List;

import com.smartfactory.imports.CleanedFile.Rejection;
import com.smartfactory.imports.CleanedFile.Row;

public interface RowWriter {

    record Result(int accepted, int duplicates, List<Rejection> rejected) {
    }

    ImportType type();

    Result write(long batchId, List<Row> rows);
}
