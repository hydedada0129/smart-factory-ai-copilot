/*
 * Responsibility: demo account settings: the master switch and one password per account.
 */
package com.smartfactory.auth;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("smartfactory.demo")
public record DemoProperties(boolean enabled, Map<String, String> passwords) {

    public DemoProperties {
        passwords = passwords == null ? Map.of() : passwords;
    }

    /** Never print the passwords. */
    @Override
    public String toString() {
        return "DemoProperties[enabled=" + enabled + "]";
    }
}
