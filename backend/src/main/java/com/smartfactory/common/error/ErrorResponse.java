/*
 * Responsibility: the single error body shape used by every endpoint (see docs/api-contract.md).
 */
package com.smartfactory.common.error;

public record ErrorResponse(int status, String error, String message, String path) {
}
