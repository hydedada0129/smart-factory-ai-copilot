/*
 * Responsibility: the logged-in user, as controllers and services see it.
 */
package com.smartfactory.auth;

public record CurrentUser(long id, String username, String displayName, Role role) {

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
