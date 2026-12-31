/* Responsibility: SQL for documents and document_chunks: store a document, find the sections closest to a question. */
package com.smartfactory.rag;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DocumentRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    public DocumentRepository(JdbcClient jdbc, JdbcTemplate batch) {
        this.jdbc = jdbc;
        this.batch = batch;
    }

    public boolean exists(String sha256) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM documents WHERE file_sha256 = :sha)").param("sha", sha256)
                .query(Boolean.class).single();
    }

    public boolean isEmpty() {
        return jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM documents)").query(Boolean.class).single();
    }

    /** Must run in a transaction. Empty if the same file was stored in the meantime. */
    public Optional<Long> save(String fileName, String sha256, long userId, List<String> chunks, List<float[]> vectors) {
        Optional<Long> id = jdbc.sql("""
                INSERT INTO documents (file_name, file_sha256, chunk_count, uploaded_by)
                VALUES (:name, :sha, :chunks, :user) ON CONFLICT (file_sha256) DO NOTHING RETURNING id
                """)
                .param("name", fileName).param("sha", sha256).param("chunks", chunks.size()).param("user", userId)
                .query(Long.class).optional();
        id.ifPresent(document -> batch.batchUpdate("""
                INSERT INTO document_chunks (document_id, chunk_index, content, embedding)
                VALUES (?, ?, ?, CAST(? AS vector))
                """, IntStream.range(0, chunks.size())
                .mapToObj(i -> new Object[] {document, i + 1, chunks.get(i), Arrays.toString(vectors.get(i))}).toList()));
        return id;
    }

    /** Closest first, by cosine distance. */
    public List<FoundChunk> closest(float[] question, int limit) {
        return jdbc.sql("""
                SELECT c.document_id, d.file_name, c.chunk_index, c.content
                FROM document_chunks c JOIN documents d ON d.id = c.document_id
                ORDER BY c.embedding <=> CAST(:question AS vector), c.id LIMIT :limit
                """)
                .param("question", Arrays.toString(question)).param("limit", limit)
                .query((rs, i) -> new FoundChunk(rs.getLong("document_id"), rs.getString("file_name"),
                        rs.getInt("chunk_index"), rs.getString("content")))
                .list();
    }
}
