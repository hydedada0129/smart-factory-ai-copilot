/*
 * Responsibility: with DEMO_MODE off, a demo account cannot log in even with its correct password.
 */
package com.smartfactory.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import com.smartfactory.auth.SessionTokens.Session;
import com.smartfactory.auth.UserRepository.Account;
import com.smartfactory.common.error.ApiException;

@SpringBootTest(properties = "smartfactory.demo.enabled=false")
@Transactional
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class DemoModeOffTest {

    @Autowired
    private AuthService auth;
    @Autowired
    private UserRepository users;
    @Autowired
    private PasswordEncoder passwords;

    @Test
    void demoAccountsAreRefusedAndExistingSessionsStopWorking() {
        Account viewer = users.findByUsername("viewer").orElseThrow();
        users.setPasswordHash(viewer.user().id(), passwords.encode("a-correct-password"));
        int version = users.findByUsername("viewer").orElseThrow().tokenVersion();

        assertThatThrownBy(() -> auth.login("viewer", "a-correct-password", "10.8.0.1"))
                .isInstanceOf(ApiException.class).hasMessage("Wrong username or password");
        Instant now = Instant.now();
        assertThat(auth.userOf(new Session(viewer.user().id(), version, now, now, now))).isEmpty();
    }
}
