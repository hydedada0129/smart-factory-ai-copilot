/*
 * Responsibility: an import that started and then failed. Carries its id, so the user can open the details.
 */
package com.smartfactory.imports;

import org.springframework.http.HttpStatus;

import com.smartfactory.common.error.ApiException;

public class ImportFailedException extends ApiException {

    private final long importId;

    public ImportFailedException(HttpStatus status, String code, String message, long importId) {
        super(status, code, message);
        this.importId = importId;
    }

    public long importId() {
        return importId;
    }
}
