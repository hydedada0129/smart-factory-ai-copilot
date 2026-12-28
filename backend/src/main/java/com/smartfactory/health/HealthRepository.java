/*
 * Responsibility: one minimal round trip to each database.
 */
package com.smartfactory.health;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class HealthRepository {

    private final JdbcClient jdbc;
    private final MongoTemplate mongo;

    public HealthRepository(JdbcClient jdbc, MongoTemplate mongo) {
        this.jdbc = jdbc;
        this.mongo = mongo;
    }

    public void pingPostgres() {
        jdbc.sql("SELECT 1").query(Integer.class).single();
    }

    public void pingMongo() {
        mongo.executeCommand(new Document("ping", 1));
    }
}
