package com.financetracker.support;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

import com.financetracker.common.config.AppProperties;

/**
 * Puts the database back to what Flyway created, for full-context tests whose requests commit on server threads
 * (so a test-level {@code @Transactional} can't roll them back). Import it and call {@link #restoreSeedState()}
 * from an {@code @AfterEach}
 *
 * The highest seeded category id is read when the bean is created, before any test runs: Spring Boot creates
 * beans that use the database only after Flyway has migrated it. Tests must not modify seeded rows (they create
 * their own), so deleting everything newer is enough
 */
@TestComponent
public class DatabaseCleaner {

    private final JdbcTemplate jdbc;
    private final long defaultUserId;
    private final long lastSeededCategoryId;

    public DatabaseCleaner(JdbcTemplate jdbc, AppProperties appProperties) {
        this.jdbc = jdbc;
        this.defaultUserId = appProperties.defaultUserId();
        this.lastSeededCategoryId = jdbc.queryForObject("SELECT max(id) FROM categories", Long.class);
    }

    public void restoreSeedState() {
        // Foreign keys: transactions → categories → users
        jdbc.update("DELETE FROM transactions");
        jdbc.update("DELETE FROM categories WHERE user_id <> ? OR id > ?", defaultUserId, lastSeededCategoryId);
        jdbc.update("DELETE FROM app_users WHERE id <> ?", defaultUserId);
    }
}
