/*
 * Responsibility: session token rules: 15-minute sliding lifetime, 8-hour cap, signature checks.
 */
package com.smartfactory.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;

import org.junit.jupiter.api.Test;

import com.smartfactory.auth.SessionTokens.IssuedToken;
import com.smartfactory.auth.SessionTokens.Session;

class SessionTokensTest {

    private static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-01-05T08:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private final MovableClock clock = new MovableClock();
    private final SessionTokens tokens = tokens("a".repeat(32));

    private SessionTokens tokens(String secret) {
        return new SessionTokens(new AuthProperties(secret, Duration.ofMinutes(15), Duration.ofHours(8)), clock);
    }

    @Test
    void expiresAfterFifteenIdleMinutes() {
        String token = tokens.start(7, 3).value();

        clock.advance(Duration.ofMinutes(15).minusSeconds(1));
        assertThat(tokens.verify(token)).hasValueSatisfying(s -> {
            assertThat(s.userId()).isEqualTo(7);
            assertThat(s.tokenVersion()).isEqualTo(3);
        });

        clock.advance(Duration.ofSeconds(1));
        assertThat(tokens.verify(token)).isEmpty();
    }

    @Test
    void anActiveUserStaysLoggedInButNeverPastEightHours() {
        Instant login = clock.instant();
        IssuedToken token = tokens.start(7, 0);

        while (true) {
            clock.advance(Duration.ofMinutes(10));
            var session = tokens.verify(token.value());
            if (session.isEmpty()) {
                break;
            }
            token = tokens.renew(session.get()).orElseThrow();
        }

        assertThat(Duration.between(login, clock.instant())).isEqualTo(Duration.ofHours(8));
    }

    @Test
    void lastRenewalIsShortenedToTheCap() {
        Instant login = clock.instant();
        clock.advance(Duration.ofHours(8).minusMinutes(5));
        Session nearlyOver = new Session(7, 0, login, clock.instant().minusSeconds(120), clock.instant().plusSeconds(60));

        assertThat(tokens.renew(nearlyOver)).map(IssuedToken::lifetime).contains(Duration.ofMinutes(5));
    }

    @Test
    void aFreshTokenIsNotRenewed() {
        Session session = tokens.verify(tokens.start(7, 0).value()).orElseThrow();
        assertThat(tokens.renew(session)).isEmpty();
    }

    @Test
    void refusesForgedTokens() {
        String[] parts = tokens.start(2, 0).value().split("\\.");
        String adminPayload = encode(decode(parts[1]).replace("\"sub\":\"2\"", "\"sub\":\"1\""));
        assertThat(adminPayload).isNotEqualTo(parts[1]);

        assertThat(tokens.verify(parts[0] + "." + adminPayload + "." + parts[2])).as("changed content").isEmpty();
        assertThat(tokens.verify(encode("{\"alg\":\"none\"}") + "." + parts[1] + ".")).as("unsigned").isEmpty();
        assertThat(tokens.verify(tokens("b".repeat(32)).start(2, 0).value())).as("another secret").isEmpty();
        assertThat(tokens.verify("not-a-token")).isEmpty();
        assertThat(tokens.verify("")).isEmpty();
    }

    @Test
    void refusesToStartWithAWeakSecret() {
        for (String weak : new String[] {null, "", "a".repeat(31)}) {
            assertThatThrownBy(() -> new AuthProperties(weak, Duration.ofMinutes(15), Duration.ofHours(8)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("JWT_SECRET");
        }
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }
}
