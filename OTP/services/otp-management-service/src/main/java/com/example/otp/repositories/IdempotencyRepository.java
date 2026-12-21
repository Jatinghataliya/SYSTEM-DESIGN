package com.example.otp.repositories;

import com.example.otp.services.CreateChallengeResult;
import com.example.otp.services.exception.IdempotencyConflictException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class IdempotencyRepository {

    private final JdbcTemplate jdbcTemplate;

    public IdempotencyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<CreateChallengeResult> findCompleted(
            UUID tenantId, String idempotencyKey, byte[] requestHash) {
        return jdbcTemplate.query("""
                SELECT i.request_hash, i.challenge_id, c.expires_at
                FROM otp_management.otp_idempotency i
                JOIN otp_management.otp_challenges c ON c.tenant_id = i.tenant_id
                                     AND c.challenge_id = i.challenge_id
                WHERE i.tenant_id = ?
                  AND i.idempotency_key = ?
                  AND i.expires_at > clock_timestamp()
                  AND i.state = 'COMPLETED'
                """, resultSet -> {
            if (!resultSet.next()) {
                return Optional.empty();
            }
            if (!java.security.MessageDigest.isEqual(requestHash, resultSet.getBytes("request_hash"))) {
                throw new IdempotencyConflictException();
            }
            return Optional.of(mapResult(resultSet));
        }, tenantId, idempotencyKey);
    }

    public Optional<CreateChallengeResult> lockOrCreate(
            UUID tenantId, String idempotencyKey, byte[] requestHash) {
        jdbcTemplate.update("""
                DELETE FROM otp_management.otp_idempotency
                WHERE tenant_id = ? AND idempotency_key = ? AND expires_at <= clock_timestamp()
                """, tenantId, idempotencyKey);
        jdbcTemplate.update("""
                INSERT INTO otp_management.otp_idempotency
                    (tenant_id, idempotency_key, request_hash, state, expires_at)
                VALUES (?, ?, ?, 'PROCESSING', clock_timestamp() + INTERVAL '24 hours')
                ON CONFLICT (tenant_id, idempotency_key) DO NOTHING
                """, tenantId, idempotencyKey, requestHash);
        return jdbcTemplate.query("""
                SELECT i.request_hash, i.challenge_id, c.expires_at
                FROM otp_management.otp_idempotency i
                LEFT JOIN otp_management.otp_challenges c ON c.tenant_id = i.tenant_id
                                           AND c.challenge_id = i.challenge_id
                WHERE i.tenant_id = ? AND i.idempotency_key = ?
                FOR UPDATE OF i
                """, resultSet -> {
            if (!resultSet.next()) {
                throw new IllegalStateException("Unable to lock idempotency record");
            }
            if (!java.security.MessageDigest.isEqual(requestHash, resultSet.getBytes("request_hash"))) {
                throw new IdempotencyConflictException();
            }
            UUID challengeId = resultSet.getObject("challenge_id", UUID.class);
            if (challengeId == null) {
                return Optional.empty();
            }
            return Optional.of(mapResult(resultSet));
        }, tenantId, idempotencyKey);
    }

    public void complete(
            UUID tenantId, String idempotencyKey, UUID challengeId) {
        int updated = jdbcTemplate.update("""
                UPDATE otp_management.otp_idempotency
                SET challenge_id = ?, state = 'COMPLETED'
                WHERE tenant_id = ? AND idempotency_key = ? AND state = 'PROCESSING'
                """, challengeId, tenantId, idempotencyKey);
        if (updated != 1) {
            throw new IllegalStateException("Unable to complete idempotency record");
        }
    }

    private static CreateChallengeResult mapResult(ResultSet resultSet) throws SQLException {
        UUID challengeId = resultSet.getObject("challenge_id", UUID.class);
        Instant expiresAt = resultSet.getTimestamp("expires_at").toInstant();
        return new CreateChallengeResult(challengeId, expiresAt);
    }
}
