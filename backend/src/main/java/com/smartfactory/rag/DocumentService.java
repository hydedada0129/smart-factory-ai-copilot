/*
 * Responsibility: imports one manual: check the file, cut it into sections, get their vectors, then store everything and
 * the audit entry in one transaction. A document is stored completely or not at all.
 */
package com.smartfactory.rag;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.smartfactory.ai.AiProvider;
import com.smartfactory.ai.AiUnavailableException;
import com.smartfactory.audit.AuditLog;
import com.smartfactory.audit.AuditLog.Outcome;
import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.RateLimiter;
import com.smartfactory.common.RateLimiter.Decision;
import com.smartfactory.common.error.ApiException;
import com.smartfactory.common.error.RateLimitException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DocumentService {

    static final int UPLOADS_PER_WINDOW = 30;
    static final Duration UPLOAD_WINDOW = Duration.ofMinutes(5);
    /** The free tier embeds 100 texts a minute; this leaves some for questions. */
    static final int MAX_CHUNKS = 80;
    private static final String ACTION = "RAG_IMPORT";

    private final TextChunker chunker;
    private final EmbeddingModel embeddings;
    private final AiProvider provider;
    private final DocumentRepository documents;
    private final RateLimiter limiter;
    private final AuditLog audit;
    private final TransactionTemplate transaction;

    public DocumentService(TextChunker chunker, EmbeddingModel embeddings, AiProvider provider, DocumentRepository documents,
                           RateLimiter limiter, AuditLog audit, PlatformTransactionManager transactions) {
        this.chunker = chunker;
        this.embeddings = embeddings;
        this.provider = provider;
        this.documents = documents;
        this.limiter = limiter;
        this.audit = audit;
        this.transaction = new TransactionTemplate(transactions);
    }

    public ImportedDocument importFile(String fileName, byte[] content, CurrentUser user, String ip) {
        Decision decision = limiter.attempt("rag-import:" + user.id(), UPLOADS_PER_WINDOW, UPLOAD_WINDOW);
        if (decision.firstRefusal()) {
            audit.record(user.id(), ACTION, Outcome.DENIED, ip, Map.of("reason", "RATE_LIMITED"));
        }
        if (!decision.allowed()) {
            throw new RateLimitException(decision.retryAfter());
        }
        try {
            return store(fileName, content, user, ip);
        } catch (ApiException e) {
            audit.record(user.id(), ACTION, Outcome.FAILED, ip, Map.of("fileName", fileName, "reason", e.code()));
            throw e;
        } catch (RuntimeException e) {
            audit.record(user.id(), ACTION, Outcome.FAILED, ip, Map.of("fileName", fileName, "reason", "INTERNAL_ERROR"));
            throw e;
        }
    }

    private ImportedDocument store(String fileName, byte[] content, CurrentUser user, String ip) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".txt") && !lower.endsWith(".md")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE_TYPE", "Only .txt and .md files can be imported");
        }
        List<String> chunks = chunker.split(plainText(content));
        if (chunks.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "The file contains no text");
        }
        if (chunks.size() > MAX_CHUNKS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DOCUMENT_TOO_LONG", "The document has " + chunks.size()
                    + " sections of about " + TextChunker.CHUNK_TOKENS + " tokens; at most " + MAX_CHUNKS
                    + " are possible. Split it into several files");
        }
        String sha256 = sha256(content);
        if (documents.exists(sha256)) {
            throw alreadyImported();
        }
        if (!provider.isConfigured()) {
            throw new AiUnavailableException("AI_NOT_CONFIGURED", "Documents are not set up on this server");
        }
        List<float[]> vectors = embeddings.ofDocument(fileName, chunks);
        return transaction.execute(tx -> {
            long id = documents.save(fileName, sha256, user.id(), chunks, vectors).orElseThrow(DocumentService::alreadyImported);
            audit.record(user.id(), ACTION, "DOCUMENT", Long.toString(id), Outcome.SUCCESS, ip,
                    Map.of("fileName", fileName, "chunks", chunks.size()));
            return new ImportedDocument(id, fileName, chunks.size());
        });
    }

    /** Invisible formatting characters are removed: they can hide text from a person that the AI would still read. */
    static String plainText(byte[] content) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENCODING", "The file is not UTF-8 text");
        }
        text = text.replace("\r\n", "\n").replace('\r', '\n').replaceAll("\\p{Cf}", "");
        if (text.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t' && c != '\f')) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENCODING", "The file is not plain text");
        }
        return text;
    }

    private static ApiException alreadyImported() {
        return new ApiException(HttpStatus.CONFLICT, "FILE_ALREADY_IMPORTED", "This file was already imported");
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
