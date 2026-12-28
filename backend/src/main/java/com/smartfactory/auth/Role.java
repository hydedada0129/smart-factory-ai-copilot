/*
 * Responsibility: the three roles. Which role may call which endpoint is defined in SecurityConfig.
 */
package com.smartfactory.auth;

public enum Role {
    ADMIN,
    ENGINEER,
    VIEWER
}
