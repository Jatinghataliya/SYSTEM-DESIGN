package com.example.otp.repositories;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;

@Repository
public class ChallengeTimeRepository {

    private final JdbcTemplate jdbcTemplate;

    public ChallengeTimeRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Instant expiryFromDatabaseTime(Duration ttl) {
        if (ttl.getNano() != 0 || ttl.getSeconds() < 1) {
            throw new IllegalArgumentException("Challenge expiry must be a positive whole number of seconds");
        }
        Timestamp expiry = jdbcTemplate.queryForObject(
                "SELECT clock_timestamp() + make_interval(secs => ?)",
                Timestamp.class,
                ttl.getSeconds());
        if (expiry == null) {
            throw new IllegalStateException("Database did not return challenge expiry");
        }
        return expiry.toInstant();
    }
}
