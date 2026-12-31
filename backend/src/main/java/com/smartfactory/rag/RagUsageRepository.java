/* Responsibility: how many questions about documents were asked in the last 24 hours, counted from the audit log. */
package com.smartfactory.rag;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class RagUsageRepository {

    public record Usage(int byUser, int byEverybody) {
    }

    private final JdbcClient jdbc;

    public RagUsageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Refused questions (DENIED) cost nothing and do not count. */
    public Usage lastDay(long userId) {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE user_id = :user) AS by_user, count(*) AS by_everybody
                FROM audit_logs
                WHERE occurred_at > now() - INTERVAL '24 hours' AND action = :action AND outcome <> 'DENIED'
                """)
                .param("user", userId).param("action", RagService.ACTION)
                .query((rs, i) -> new Usage(rs.getInt("by_user"), rs.getInt("by_everybody"))).single();
    }
}
