/*
 * Responsibility: both databases must answer, and repeated calls reuse the answer for a few seconds.
 */
package com.smartfactory.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HealthServiceTest {

    private static final Instant START = Instant.parse("2026-01-05T08:00:00Z");

    private final HealthRepository repository = mock();
    private final Clock clock = mock();
    private final HealthService service = new HealthService(repository, clock);

    @BeforeEach
    void setTime() {
        when(clock.instant()).thenReturn(START);
    }

    @Test
    void upWhenBothAnswer() {
        assertThat(service.isUp()).isTrue();
    }

    @Test
    void downWhenPostgresFails() {
        doThrow(new IllegalStateException("down")).when(repository).pingPostgres();
        assertThat(service.isUp()).isFalse();
    }

    @Test
    void downWhenMongoFails() {
        doThrow(new IllegalStateException("down")).when(repository).pingMongo();
        assertThat(service.isUp()).isFalse();
    }

    @Test
    void asksTheDatabasesAtMostOnceInFiveSeconds() {
        service.isUp();
        when(clock.instant()).thenReturn(START.plusSeconds(5));
        service.isUp();
        verify(repository, times(1)).pingPostgres();

        when(clock.instant()).thenReturn(START.plusSeconds(6));
        service.isUp();
        verify(repository, times(2)).pingPostgres();
    }
}
