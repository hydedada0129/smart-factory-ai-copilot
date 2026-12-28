/*
 * Responsibility: at startup, and only while DEMO_MODE=true, stores the BCrypt hash of each demo password
 * from the environment. Does nothing otherwise, and login refuses demo accounts when the mode is off.
 */
package com.smartfactory.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import com.smartfactory.auth.UserRepository.Account;

@Component
public class DemoAccounts implements ApplicationRunner {

    static final int MINIMUM_PASSWORD_LENGTH = 12;
    private static final Logger log = LoggerFactory.getLogger(DemoAccounts.class);

    private final DemoProperties demo;
    private final UserRepository users;
    private final PasswordEncoder passwords;

    public DemoAccounts(DemoProperties demo, UserRepository users, PasswordEncoder passwords) {
        this.demo = demo;
        this.users = users;
        this.passwords = passwords;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!demo.enabled()) {
            return;
        }
        log.warn("DEMO_MODE is on: demo accounts can log in. Never use this outside a local demo.");
        demo.passwords().forEach((username, password) -> {
            if (password.isBlank()) {
                return;
            }
            if (password.length() < MINIMUM_PASSWORD_LENGTH) {
                throw new IllegalStateException("The demo password for '" + username + "' is shorter than "
                        + MINIMUM_PASSWORD_LENGTH + " characters");
            }
            users.findByUsername(username).filter(Account::demo).ifPresent(account -> {
                String hash = account.passwordHash();
                if (!hash.startsWith("$2") || !passwords.matches(password, hash)) {
                    users.setPasswordHash(account.user().id(), passwords.encode(password));
                }
            });
        });
    }
}
