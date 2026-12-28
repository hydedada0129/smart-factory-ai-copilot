/*
 * Responsibility: stops startup when a database account or password is missing. Without this the backend
 * would start and fail on its first query. (JWT_SECRET is checked in AuthProperties.)
 */
package com.smartfactory.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

@Component
public class RequiredSettings {

    /** {@code @Value} fails on an unset variable; the checks below also catch one that is set but empty. */
    public RequiredSettings(@Value("${spring.datasource.username}") String dbUser,
                            @Value("${spring.datasource.password}") String dbPassword,
                            @Value("${spring.data.mongodb.uri}") String mongoUri) {
        Assert.hasText(dbUser, "APP_DB_USER is empty; run scripts/init-env.sh");
        Assert.hasText(dbPassword, "APP_DB_PASSWORD is empty; run scripts/init-env.sh");
        Assert.isTrue(!mongoUri.contains("//:") && !mongoUri.contains(":@"),
                "APP_MONGO_USER or APP_MONGO_PASSWORD is empty; run scripts/init-env.sh");
    }
}
