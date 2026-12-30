/* Responsibility: the AI provider gave no usable answer. The technical cause is only in the log. */
package com.smartfactory.ai;

import com.smartfactory.common.error.ApiException;

import org.springframework.http.HttpStatus;

public class AiUnavailableException extends ApiException {

    public AiUnavailableException(String code, String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, code, message);
    }
}
