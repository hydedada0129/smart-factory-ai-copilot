/*
 * Responsibility: validates page and size once for every paged endpoint.
 */
package com.smartfactory.common;

import org.springframework.http.HttpStatus;

import com.smartfactory.common.error.ApiException;

public record PageRequest(int page, int size) {

    public static final int MAX_SIZE = 200;
    private static final int MAX_PAGE = 1_000_000;

    public PageRequest {
        if (page < 0 || page > MAX_PAGE || size < 1 || size > MAX_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE",
                    "page must be 0 to " + MAX_PAGE + " and size must be 1 to " + MAX_SIZE);
        }
    }

    public long offset() {
        return (long) page * size;
    }
}
