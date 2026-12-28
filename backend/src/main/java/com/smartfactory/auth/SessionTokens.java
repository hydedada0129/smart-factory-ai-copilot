/*
 * Responsibility: creates and checks the signed session token (JWT, HS256) stored in the session cookie.
 * The token says who logged in and when; the role is always read from the database, never from the token.
 */
package com.smartfactory.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

@Component
public class SessionTokens {

    private static final String LOGIN_AT = "auth_time";
    private static final String VERSION = "ver";
    /** Avoids sending a new cookie with every single request. */
    private static final Duration RENEW_AFTER = Duration.ofMinutes(1);

    /** A verified token. */
    public record Session(long userId, int tokenVersion, Instant loginAt, Instant issuedAt, Instant expiresAt) {
    }

    public record IssuedToken(String value, Duration lifetime) {

        @Override
        public String toString() {
            return "IssuedToken[lifetime=" + lifetime + "]";
        }
    }

    private final AuthProperties properties;
    private final Clock clock;
    private final NimbusJwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    public SessionTokens(AuthProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        SecretKey key = new SecretKeySpec(properties.jwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        JwtTimestampValidator expiry = new JwtTimestampValidator(Duration.ZERO);   // the default allows 60 extra seconds
        expiry.setClock(clock);
        this.decoder.setJwtValidator(expiry);
    }

    public IssuedToken start(long userId, int tokenVersion) {
        return issue(userId, tokenVersion, now());
    }

    /** A fresh token for an active user, or empty if the current one is new enough. Keeps the login time. */
    public Optional<IssuedToken> renew(Session session) {
        if (now().isBefore(session.issuedAt().plus(RENEW_AFTER))) {
            return Optional.empty();
        }
        return Optional.of(issue(session.userId(), session.tokenVersion(), session.loginAt()));
    }

    private IssuedToken issue(long userId, int tokenVersion, Instant loginAt) {
        Instant now = now();
        Instant sliding = now.plus(properties.sessionLifetime());
        Instant cap = loginAt.plus(properties.sessionMaximum());
        Instant expiresAt = sliding.isBefore(cap) ? sliding : cap;
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(Long.toString(userId))
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim(LOGIN_AT, loginAt.getEpochSecond())
                .claim(VERSION, tokenVersion)
                .build();
        String value = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        return new IssuedToken(value, Duration.between(now, expiresAt));
    }

    /** Empty for anything that is not a currently valid token signed by us. */
    public Optional<Session> verify(String token) {
        try {
            Jwt jwt = decoder.decode(token);
            Number loginAt = jwt.getClaim(LOGIN_AT);
            Number version = jwt.getClaim(VERSION);
            if (loginAt == null || version == null || jwt.getExpiresAt() == null || jwt.getIssuedAt() == null) {
                return Optional.empty();
            }
            Session session = new Session(Long.parseLong(jwt.getSubject()), version.intValue(),
                    Instant.ofEpochSecond(loginAt.longValue()), jwt.getIssuedAt(), jwt.getExpiresAt());
            // Checked here as well: the library still accepts a token in the very second it expires.
            boolean current = now().isBefore(session.expiresAt())
                    && now().isBefore(session.loginAt().plus(properties.sessionMaximum()));
            return current ? Optional.of(session) : Optional.empty();
        } catch (JwtException | NumberFormatException e) {
            return Optional.empty();
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
