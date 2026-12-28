/*
 * Responsibility: the MongoDB side of an import: the exact uploaded file and a timeline of what happened.
 * The database account can only add and read, so this history cannot be rewritten.
 */
package com.smartfactory.imports;

import java.time.Instant;
import java.util.Date;
import java.util.List;

import org.bson.Document;
import org.bson.types.Binary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

@Component
public class ImportRecorder {

    private static final String FILES = "raw_files";
    private static final String EVENTS = "import_events";
    private static final Logger log = LoggerFactory.getLogger(ImportRecorder.class);

    public record Event(String stage, String message, Instant at) {
    }

    private final MongoTemplate mongo;

    public ImportRecorder(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /** Must succeed: without the original file an import cannot be traced back later. */
    public void saveFile(long batchId, String fileName, String sha256, byte[] content) {
        mongo.getCollection(FILES).insertOne(new Document("importBatchId", batchId).append("fileName", fileName)
                .append("sha256", sha256).append("receivedAt", new Date()).append("content", new Binary(content)));
    }

    /** A missing timeline entry must not change the outcome; PostgreSQL holds the authoritative status. */
    public void event(long batchId, String stage, String message) {
        try {
            mongo.getCollection(EVENTS).insertOne(new Document("importBatchId", batchId).append("stage", stage)
                    .append("message", message).append("at", new Date()));
        } catch (RuntimeException e) {
            log.warn("Import {}: could not record {}", batchId, stage, e);
        }
    }

    public List<Event> events(long batchId) {
        try {
            Query query = Query.query(Criteria.where("importBatchId").is(batchId)).with(Sort.by("at", "_id"));
            return mongo.find(query, Document.class, EVENTS).stream()
                    .map(d -> new Event(d.getString("stage"), d.getString("message"), d.getDate("at").toInstant()))
                    .toList();
        } catch (RuntimeException e) {
            log.warn("Import {}: could not read the timeline", batchId, e);
            return List.of();
        }
    }
}
