/*
 * Responsibility: login settings. Refuses to start with a JWT secret that is too short to be safe.
 */
package com.smartfactory.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("smartfactory.auth")
public record AuthProperties(String jwtSecret, Duration sessionLifetime, Duration sessionMaximum) {

    static final int MINIMUM_SECRET_BYTES = 32;

    public AuthProperties {
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MINIMUM_SECRET_BYTES) {
            throw new IllegalArgumentException("JWT_SECRET must be at least " + MINIMUM_SECRET_BYTES
                    + " bytes; create one with scripts/init-env.sh");
        }
    }

    /** Never print the secret. */
    @Override
    public String toString() {
        return "AuthProperties[sessionLifetime=" + sessionLifetime + ", sessionMaximum=" + sessionMaximum + "]";
    }
}
