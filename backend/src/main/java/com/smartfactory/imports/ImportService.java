/*
 * Responsibility: runs one import from upload to final status, inside the upload request:
 *   1. claim the file (committed at once, so a second upload of it is refused)
 *   2. keep the original in MongoDB
 *   3. have the data-service check every row
 *   4. in ONE transaction: apply the rules, store rows and rejections, finish the batch, write the audit log
 * Any failure marks the batch FAILED and stores no factory data. See docs/data-rules.md, section 5.
 */
package com.smartfactory.imports;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.smartfactory.audit.AuditLog;
import com.smartfactory.audit.AuditLog.Outcome;
import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;
import com.smartfactory.common.RateLimiter;
import com.smartfactory.common.RateLimiter.Decision;
import com.smartfactory.common.error.ApiException;
import com.smartfactory.common.error.RateLimitException;
import com.smartfactory.imports.CleanedFile.Rejection;
import com.smartfactory.imports.ImportBatchRepository.Counts;
import com.smartfactory.rules.ImportStatus;

@Service
public class ImportService {

    static final int UPLOADS_PER_WINDOW = 30;
    static final Duration UPLOAD_WINDOW = Duration.ofMinutes(5);
    static final int MAX_REJECTIONS_SHOWN = 100;
    /** With the other timeouts this stays well under ImportStatus.ABANDONED_AFTER. */
    private static final int WRITE_TIMEOUT_SECONDS = 120;
    private static final int TURN_TIMEOUT_SECONDS = 60;
    /** Any constant: imports write one at a time, so the rules always see a settled database. */
    private static final long WRITE_LOCK = 7_301_001L;
    private static final Logger log = LoggerFactory.getLogger(ImportService.class);

    private record Failure(HttpStatus status, String code, String message) {
    }

    private final ImportBatchRepository batches;
    private final ImportRecorder recorder;
    private final DataServiceClient dataService;
    private final Map<ImportType, RowWriter> writers;
    private final RateLimiter limiter;
    private final AuditLog audit;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final ReentrantLock writeTurn = new ReentrantLock(true);
    private final Set<Long> usersImporting = ConcurrentHashMap.newKeySet();

    public ImportService(ImportBatchRepository batches, ImportRecorder recorder, DataServiceClient dataService,
                         List<RowWriter> writers, RateLimiter limiter, AuditLog audit, JdbcClient jdbc,
                         PlatformTransactionManager transactions) {
        this.batches = batches;
        this.recorder = recorder;
        this.dataService = dataService;
        this.writers = writers.stream().collect(Collectors.toMap(RowWriter::type, Function.identity()));
        this.limiter = limiter;
        this.audit = audit;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setTimeout(WRITE_TIMEOUT_SECONDS);
    }

    public ImportDetail importFile(ImportType type, String fileName, byte[] content, CurrentUser user, String ip) {
        Decision decision = limiter.attempt("import:" + user.id(), UPLOADS_PER_WINDOW, UPLOAD_WINDOW);
        if (!decision.allowed()) {
            throw new RateLimitException(decision.retryAfter());
        }
        if (!usersImporting.add(user.id())) {
            throw new ApiException(HttpStatus.CONFLICT, "ANOTHER_IMPORT_RUNNING",
                    "Your previous upload is still being imported");
        }
        try {
            String sha256 = sha256(content);
            long batchId = claim(type, fileName, sha256, user.id());
            run(batchId, type, fileName, sha256, content, user, ip);
            return detail(batchId, user);
        } finally {
            usersImporting.remove(user.id());
        }
    }

    /** Does not say who imported the file: that may be someone whose imports this user may not see. */
    private long claim(ImportType type, String fileName, String sha256, long userId) {
        batches.failAbandoned(type, sha256).ifPresent(old ->
                recorder.event(old, "FAILED", "ABANDONED: replaced by a new upload of the same file"));
        return batches.start(type, fileName, sha256, userId).orElseThrow(() -> batches.wasImported(type, sha256)
                ? new ApiException(HttpStatus.CONFLICT, "FILE_ALREADY_IMPORTED", "This file was already imported")
                : new ApiException(HttpStatus.CONFLICT, "IMPORT_IN_PROGRESS", "This file is being imported right now"));
    }

    private void run(long batchId, ImportType type, String fileName, String sha256, byte[] content, CurrentUser user,
                     String ip) {
        Failure failure;
        try {
            recorder.saveFile(batchId, fileName, sha256, content);
            recorder.event(batchId, "RECEIVED", fileName + ", " + content.length + " bytes");
            CleanedFile file = dataService.clean(type, decode(content));
            recorder.event(batchId, "CHECKED", file.totalRows() + " rows, " + file.rejected().size() + " unreadable");
            ImportStatus status = storeInTurn(batchId, type, file, user, ip);
            recorder.event(batchId, status.name(), "Finished");
            if (status != ImportStatus.FAILED) {
                return;
            }
            throw new ImportFailedException(HttpStatus.BAD_REQUEST, "NO_VALID_ROWS",
                    "Every row was rejected; nothing was imported", batchId);
        } catch (ImportFailedException e) {
            throw e;                                                            // already recorded by store()
        } catch (ApiException e) {
            failure = new Failure(e.status(), e.code(), e.getMessage());
        } catch (RuntimeException e) {
            log.error("Import {} failed", batchId, e);
            failure = new Failure(HttpStatus.INTERNAL_SERVER_ERROR, "IMPORT_ERROR",
                    "The import failed and nothing was stored; try again");
        }
        fail(batchId, failure, user, ip);
        throw new ImportFailedException(failure.status(), failure.code(), failure.message(), batchId);
    }

    /**
     * Waits for its turn before opening a transaction, so waiting imports do not use up the connection pool.
     * The PostgreSQL lock inside store() covers the case of several backends.
     */
    private ImportStatus storeInTurn(long batchId, ImportType type, CleanedFile file, CurrentUser user, String ip) {
        boolean myTurn = false;
        try {
            myTurn = writeTurn.tryLock(TURN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!myTurn) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "IMPORTS_BUSY",
                    "Other imports are taking too long; upload the file again later");
        }
        try {
            return transaction.execute(tx -> store(batchId, type, file, user, ip));
        } finally {
            writeTurn.unlock();
        }
    }

    /** One transaction: either everything here is stored or nothing is. */
    private ImportStatus store(long batchId, ImportType type, CleanedFile file, CurrentUser user, String ip) {
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", WRITE_LOCK).query(rs -> { });
        RowWriter.Result result = writers.get(type).write(batchId, file.accepted());

        List<Rejection> rejected = new ArrayList<>(file.rejected());
        rejected.addAll(result.rejected());
        batches.saveRejections(batchId, rejected);
        Counts counts = new Counts(file.totalRows(), result.accepted(), result.duplicates(), rejected.size());
        boolean nothingValid = rejected.size() == file.totalRows();
        ImportStatus status = nothingValid ? ImportStatus.FAILED
                : rejected.isEmpty() ? ImportStatus.COMPLETED : ImportStatus.COMPLETED_WITH_REJECTIONS;
        if (!batches.finish(batchId, status, counts, nothingValid ? "NO_VALID_ROWS" : null,
                nothingValid ? "Every row was rejected; nothing was imported" : null)) {
            // Took over 5 minutes and another upload has replaced this one: undo everything above.
            throw new IllegalStateException("Import " + batchId + " is no longer PROCESSING");
        }
        audit.record(user.id(), "IMPORT", "IMPORT", Long.toString(batchId),
                nothingValid ? Outcome.FAILED : Outcome.SUCCESS, ip,
                Map.of("type", type, "accepted", counts.accepted(), "rejected", counts.rejected()));
        return status;
    }

    /** If PostgreSQL itself is down the batch stays PROCESSING until it counts as abandoned. */
    private void fail(long batchId, Failure failure, CurrentUser user, String ip) {
        try {
            transaction.executeWithoutResult(tx -> {
                if (batches.finish(batchId, ImportStatus.FAILED, Counts.NONE, failure.code(), failure.message())) {
                    audit.record(user.id(), "IMPORT", "IMPORT", Long.toString(batchId), Outcome.FAILED, ip,
                            Map.of("error", failure.code()));
                }
            });
        } catch (RuntimeException e) {
            log.error("Import {} could not be marked FAILED", batchId, e);
        }
        recorder.event(batchId, "FAILED", failure.code() + ": " + failure.message());
    }

    public Page<ImportBatch> list(CurrentUser user, PageRequest page) {
        Long owner = ownerFilter(user);
        return Page.of(batches.page(owner, page), page, batches.count(owner));
    }

    /** 404 for someone else's import, so ids cannot be used to find out what exists. */
    public ImportDetail detail(long id, CurrentUser user) {
        ImportBatch batch = batches.find(id, ownerFilter(user)).orElseThrow(() -> ApiException.notFound("Import", id));
        return new ImportDetail(batch, batches.rejectionSummary(id), batches.rejections(id, MAX_REJECTIONS_SHOWN),
                recorder.events(id));
    }

    private static Long ownerFilter(CurrentUser user) {
        return user.isAdmin() ? null : user.id();
    }

    private static String decode(byte[] content) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENCODING", "The file is not UTF-8 text");
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
