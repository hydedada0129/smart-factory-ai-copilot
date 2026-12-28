/*
 * Responsibility: PostgreSQL access to users.
 */
package com.smartfactory.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    /** A users row, including what only the login code may see. */
    public record Account(CurrentUser user, String passwordHash, boolean demo, boolean enabled, int tokenVersion) {

        @Override
        public String toString() {
            return "Account[user=" + user + "]";
        }
    }

    private static final String SELECT = """
            SELECT id, username, display_name, role, password_hash, is_demo, enabled, token_version FROM users
            """;

    private final JdbcClient jdbc;

    public UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Account> findByUsername(String username) {
        return jdbc.sql(SELECT + "WHERE username = :username").param("username", username)
                .query(UserRepository::map).optional();
    }

    public Optional<Account> findById(long id) {
        return jdbc.sql(SELECT + "WHERE id = :id").param("id", id).query(UserRepository::map).optional();
    }

    /** Also cancels the user's existing sessions. */
    public void setPasswordHash(long id, String hash) {
        jdbc.sql("UPDATE users SET password_hash = :hash, token_version = token_version + 1 WHERE id = :id")
                .param("hash", hash).param("id", id).update();
    }

    public void cancelSessions(long id) {
        jdbc.sql("UPDATE users SET token_version = token_version + 1 WHERE id = :id").param("id", id).update();
    }

    private static Account map(ResultSet rs, int row) throws SQLException {
        CurrentUser user = new CurrentUser(rs.getLong("id"), rs.getString("username"), rs.getString("display_name"),
                Role.valueOf(rs.getString("role")));
        return new Account(user, rs.getString("password_hash"), rs.getBoolean("is_demo"), rs.getBoolean("enabled"),
                rs.getInt("token_version"));
    }
}
