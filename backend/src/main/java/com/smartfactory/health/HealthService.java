/*
 * Responsibility: decides whether the backend is usable. The reason for a failure goes to the log only.
 * The endpoint is public, so the answer is reused for a few seconds to keep it from loading the databases.
 */
package com.smartfactory.health;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class HealthService {

    static final Duration REUSE_FOR = Duration.ofSeconds(5);
    private static final Logger log = LoggerFactory.getLogger(HealthService.class);

    private final HealthRepository repository;
    private final Clock clock;
    private Instant checkedAt = Instant.MIN;
    private boolean up;

    public HealthService(HealthRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public synchronized boolean isUp() {
        Instant now = clock.instant();
        if (checkedAt.isBefore(now.minus(REUSE_FOR))) {
            up = answers("PostgreSQL", repository::pingPostgres) & answers("MongoDB", repository::pingMongo);
            checkedAt = clock.instant();
        }
        return up;
    }

    private static boolean answers(String name, Runnable ping) {
        try {
            ping.run();
            return true;
        } catch (RuntimeException e) {
            log.error("Health check: {} does not answer", name, e);
            return false;
        }
    }
}
