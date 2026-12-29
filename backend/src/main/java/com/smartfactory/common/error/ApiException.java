/* Responsibility: the one exception services throw for errors the client should see. */
package com.smartfactory.common.error;

import org.springframework.http.HttpStatus;

/**
 * An expected, client-facing error. Carries the HTTP status and the stable
 * error code from docs/api-contract.md; GlobalExceptionHandler turns it into JSON.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public static ApiException notFound(String what, Object id) {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " " + id + " not found");
    }
}
