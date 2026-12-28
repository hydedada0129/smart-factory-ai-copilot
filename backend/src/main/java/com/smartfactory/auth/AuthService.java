/*
 * Responsibility: login, logout and "whose session is this". Every login attempt is rate limited and
 * audited. All login failures look the same from outside, so they do not reveal which accounts exist.
 */
package com.smartfactory.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartfactory.audit.AuditLog;
import com.smartfactory.audit.AuditLog.Outcome;
import com.smartfactory.common.RateLimiter;
import com.smartfactory.common.RateLimiter.Decision;
import com.smartfactory.auth.SessionTokens.IssuedToken;
import com.smartfactory.auth.SessionTokens.Session;
import com.smartfactory.auth.UserRepository.Account;
import com.smartfactory.common.error.ApiException;
import com.smartfactory.common.error.RateLimitException;

@Service
public class AuthService {

    static final int ATTEMPTS_PER_USER_AND_IP = 5;
    static final int ATTEMPTS_PER_IP = 30;
    static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(5);
    private static final int BCRYPT_MAX_BYTES = 72;

    public record LoginResult(CurrentUser user, IssuedToken token) {
    }

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final SessionTokens tokens;
    private final RateLimiter limiter;
    private final AuditLog audit;
    private final DemoProperties demo;
    /** Compared against when the user does not exist, so that case takes as long as a wrong password. */
    private final String unusedHash;

    public AuthService(UserRepository users, PasswordEncoder passwords, SessionTokens tokens, RateLimiter limiter,
                       AuditLog audit, DemoProperties demo) {
        this.users = users;
        this.passwords = passwords;
        this.tokens = tokens;
        this.limiter = limiter;
        this.audit = audit;
        this.demo = demo;
        this.unusedHash = passwords.encode(UUID.randomUUID().toString());
    }

    public LoginResult login(String username, String password, String ip) {
        String userKey = "login:" + ip + ":" + username;
        check(limiter.attempt("login:" + ip, ATTEMPTS_PER_IP, ATTEMPT_WINDOW), ip);
        check(limiter.attempt(userKey, ATTEMPTS_PER_USER_AND_IP, ATTEMPT_WINDOW), ip);

        Optional<Account> account = users.findByUsername(username);
        String hash = account.map(Account::passwordHash).filter(h -> h.startsWith("$2")).orElse(unusedHash);
        boolean passwordMatches = password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES
                && passwords.matches(password, hash);
        if (account.isEmpty() || !passwordMatches || !mayLogIn(account.get())) {
            // The typed name is not stored: people sometimes type their password into that field.
            audit.record(account.map(a -> a.user().id()).orElse(null), "LOGIN", Outcome.FAILED, ip, Map.of());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Wrong username or password");
        }

        CurrentUser user = account.get().user();
        limiter.forget(userKey);
        audit.record(user.id(), "LOGIN", Outcome.SUCCESS, ip, Map.of());
        return new LoginResult(user, tokens.start(user.id(), account.get().tokenVersion()));
    }

    /** Ends every session of this user, on all devices. */
    @Transactional
    public void logout(CurrentUser user, String ip) {
        users.cancelSessions(user.id());
        audit.record(user.id(), "LOGOUT", Outcome.SUCCESS, ip, Map.of());
    }

    /** The user behind a verified token, if the account may still log in and the session was not cancelled. */
    public Optional<CurrentUser> userOf(Session session) {
        return users.findById(session.userId())
                .filter(a -> a.tokenVersion() == session.tokenVersion() && mayLogIn(a))
                .map(Account::user);
    }

    private boolean mayLogIn(Account account) {
        return account.enabled() && (!account.demo() || demo.enabled());
    }

    private void check(Decision decision, String ip) {
        if (decision.firstRefusal()) {
            audit.record(null, "LOGIN", Outcome.DENIED, ip, Map.of("reason", "RATE_LIMITED"));
        }
        if (!decision.allowed()) {
            throw new RateLimitException(decision.retryAfter());
        }
    }
}
