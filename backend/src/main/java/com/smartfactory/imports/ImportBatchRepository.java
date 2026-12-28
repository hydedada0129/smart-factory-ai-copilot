/*
 * Responsibility: PostgreSQL access to import batches and rejected rows. start() is what stops the same
 * file from being processed twice; finish() only succeeds while the batch is still PROCESSING.
 */
package com.smartfactory.imports;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartfactory.common.PageRequest;
import com.smartfactory.imports.CleanedFile.Rejection;
import com.smartfactory.imports.ImportDetail.ReasonCount;
import com.smartfactory.rules.ImportStatus;

@Repository
public class ImportBatchRepository {

    public record Counts(int total, int accepted, int duplicates, int rejected) {
        static final Counts NONE = new Counts(0, 0, 0, 0);
    }

    private static final String SELECT = """
            SELECT b.*, u.display_name FROM import_batches b JOIN users u ON u.id = b.submitted_by
            """;

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;
    private final ObjectMapper json;

    public ImportBatchRepository(JdbcClient jdbc, JdbcTemplate batch, ObjectMapper json) {
        this.jdbc = jdbc;
        this.batch = batch;
        this.json = json;
    }

    /** Marks a batch left behind by a backend that stopped. Returns its id if there was one. */
    public Optional<Long> failAbandoned(ImportType type, String sha256) {
        return jdbc.sql("""
                UPDATE import_batches SET status = 'FAILED', finished_at = now(), error_code = 'ABANDONED',
                       error_message = 'The import did not finish'
                WHERE import_type = :type AND file_sha256 = :sha AND status = 'PROCESSING'
                  AND created_at < now() - make_interval(secs => :seconds)
                RETURNING id
                """)
                .param("type", type.name()).param("sha", sha256)
                .param("seconds", (double) ImportStatus.ABANDONED_AFTER.toSeconds())
                .query(Long.class).optional();
    }

    /** Empty if the same file is being imported or was imported before. PostgreSQL lets exactly one in. */
    public Optional<Long> start(ImportType type, String fileName, String sha256, long userId) {
        return jdbc.sql("""
                INSERT INTO import_batches (import_type, file_name, file_sha256, status, submitted_by)
                VALUES (:type, :name, :sha, 'PROCESSING', :user)
                ON CONFLICT (import_type, file_sha256) WHERE status <> 'FAILED' DO NOTHING
                RETURNING id
                """)
                .param("type", type.name()).param("name", fileName).param("sha", sha256).param("user", userId)
                .query(Long.class).optional();
    }

    public boolean wasImported(ImportType type, String sha256) {
        return jdbc.sql("""
                SELECT count(*) > 0 FROM import_batches WHERE import_type = :type AND file_sha256 = :sha
                  AND status IN ('COMPLETED', 'COMPLETED_WITH_REJECTIONS')
                """)
                .param("type", type.name()).param("sha", sha256).query(Boolean.class).single();
    }

    public boolean finish(long id, ImportStatus status, Counts counts, String errorCode, String errorMessage) {
        return jdbc.sql("""
                UPDATE import_batches SET status = :status, finished_at = now(), total_rows = :total,
                       accepted_rows = :accepted, duplicate_rows = :duplicates, rejected_rows = :rejected,
                       error_code = :code, error_message = :message
                WHERE id = :id AND status = 'PROCESSING'
                """)
                .param("id", id).param("status", status.name())
                .param("total", counts.total()).param("accepted", counts.accepted())
                .param("duplicates", counts.duplicates()).param("rejected", counts.rejected())
                .param("code", errorCode, Types.VARCHAR).param("message", errorMessage, Types.VARCHAR)
                .update() == 1;
    }

    public void saveRejections(long id, List<Rejection> rejections) {
        batch.batchUpdate("""
                INSERT INTO import_rejections (import_batch_id, row_number, reason, message, raw)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb))
                """, rejections, 1000, (ps, r) -> {
            ps.setLong(1, id);
            ps.setInt(2, r.rowNumber());
            ps.setString(3, r.reason());
            ps.setString(4, r.message());
            ps.setString(5, write(r.raw()));
        });
    }

    /** {@code submittedBy} null means everyone's. Newest first. */
    public List<ImportBatch> page(Long submittedBy, PageRequest page) {
        return jdbc.sql(SELECT + """
                WHERE CAST(:user AS bigint) IS NULL OR b.submitted_by = :user
                ORDER BY b.created_at DESC, b.id DESC LIMIT :limit OFFSET :offset
                """)
                .param("user", submittedBy, Types.BIGINT).param("limit", page.size()).param("offset", page.offset())
                .query(ImportBatchRepository::map).list();
    }

    public long count(Long submittedBy) {
        return jdbc.sql("""
                SELECT count(*) FROM import_batches WHERE CAST(:user AS bigint) IS NULL OR submitted_by = :user
                """)
                .param("user", submittedBy, Types.BIGINT).query(Long.class).single();
    }

    public Optional<ImportBatch> find(long id, Long submittedBy) {
        return jdbc.sql(SELECT + "WHERE b.id = :id AND (CAST(:user AS bigint) IS NULL OR b.submitted_by = :user)")
                .param("id", id).param("user", submittedBy, Types.BIGINT)
                .query(ImportBatchRepository::map).optional();
    }

    public List<ReasonCount> rejectionSummary(long id) {
        return jdbc.sql("""
                SELECT reason, count(*) AS rows FROM import_rejections WHERE import_batch_id = :id
                GROUP BY reason ORDER BY rows DESC, reason
                """)
                .param("id", id)
                .query((rs, i) -> new ReasonCount(rs.getString("reason"), rs.getLong("rows"))).list();
    }

    public List<Rejection> rejections(long id, int limit) {
        return jdbc.sql("""
                SELECT row_number, reason, message, raw FROM import_rejections WHERE import_batch_id = :id
                ORDER BY row_number LIMIT :limit
                """)
                .param("id", id).param("limit", limit)
                .query((rs, i) -> new Rejection(rs.getInt("row_number"), rs.getString("reason"),
                        rs.getString("message"), read(rs.getString("raw"))))
                .list();
    }

    private static ImportBatch map(ResultSet rs, int row) throws SQLException {
        Timestamp finished = rs.getTimestamp("finished_at");
        return new ImportBatch(rs.getLong("id"), ImportType.valueOf(rs.getString("import_type")),
                rs.getString("file_name"), ImportStatus.valueOf(rs.getString("status")), rs.getString("display_name"),
                rs.getInt("total_rows"), rs.getInt("accepted_rows"), rs.getInt("duplicate_rows"),
                rs.getInt("rejected_rows"), rs.getString("error_code"), rs.getString("error_message"),
                rs.getTimestamp("created_at").toInstant(), finished == null ? null : finished.toInstant());
    }

    private String write(Map<String, String> raw) {
        try {
            return json.writeValueAsString(raw);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A map of text is always valid JSON", e);
        }
    }

    private Map<String, String> read(String raw) {
        try {
            return json.readValue(raw, new TypeReference<>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("import_rejections.raw is not a JSON object of text", e);
        }
    }
}
