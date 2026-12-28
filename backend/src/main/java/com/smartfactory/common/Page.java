/*
 * Responsibility: response shape of every paged endpoint.
 */
package com.smartfactory.common;

import java.util.List;

public record Page<T>(List<T> items, int page, int size, long total) {

    public static <T> Page<T> of(List<T> items, PageRequest request, long total) {
        return new Page<>(items, request.page(), request.size(), total);
    }
}
