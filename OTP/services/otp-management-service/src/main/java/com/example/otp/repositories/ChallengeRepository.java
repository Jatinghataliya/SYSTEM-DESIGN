package com.example.otp.repositories;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;
import com.example.otp.domain.VerificationStatus;
import com.example.otp.security.DeliveryPayloadEncryptor;
import com.example.otp.services.ChallengePolicy;
import com.example.otp.services.VerificationResult;
import com.example.otp.services.exception.ActiveChallengeException;
import com.example.otp.services.exception.ChallengeNotFoundException;
import com.example.otp.services.exception.ChallengePreparationExpiredException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ChallengeRepository {

    private final JdbcTemplate jdbcTemplate;

    public ChallengeRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<OtpVerificationData> findOtpVerificationData(UUID tenantId, UUID challengeId) {
        List<OtpVerificationData> results = jdbcTemplate.query("""
                SELECT purpose, hmac_key_id, otp_hmac
                FROM otp_management.otp_challenges
                WHERE tenant_id = ? AND challenge_id = ?
                """, (resultSet, rowNumber) -> new OtpVerificationData(
                ChallengePurpose.valueOf(resultSet.getString("purpose")),
                resultSet.getString("hmac_key_id"),
                resultSet.getBytes("otp_hmac")), tenantId, challengeId);
        return results.stream().findFirst();
    }

    public VerificationResult verifyLocked(UUID tenantId, UUID challengeId, boolean codeMatches) {
        VerificationSnapshot snapshot = jdbcTemplate.query("""
                SELECT status, attempts, max_attempts,
                       expires_at <= clock_timestamp() AS expired
                FROM otp_management.otp_challenges
                WHERE tenant_id = ? AND challenge_id = ?
                FOR UPDATE
                """, resultSet -> resultSet.next()
                ? new VerificationSnapshot(
                        resultSet.getString("status"),
                        resultSet.getInt("attempts"),
                        resultSet.getInt("max_attempts"),
                        resultSet.getBoolean("expired"))
                : null, tenantId, challengeId);
        if (snapshot == null) {
            throw new ChallengeNotFoundException();
        }

        if (!"ACTIVE".equals(snapshot.status())) {
            return terminalResult(snapshot);
        }
        if (snapshot.expired()) {
            return expireLockedChallenge(tenantId, challengeId);
        }
        if (snapshot.attempts() >= snapshot.maxAttempts()) {
            jdbcTemplate.update("""
                    UPDATE otp_management.otp_challenges
                    SET status = 'LOCKED', updated_at = clock_timestamp()
                    WHERE tenant_id = ? AND challenge_id = ? AND status = 'ACTIVE'
                    """, tenantId, challengeId);
            return result(VerificationStatus.LOCKED, 0);
        }

        if (codeMatches) {
            int updated = jdbcTemplate.update("""
                    UPDATE otp_management.otp_challenges
                    SET status = 'VERIFIED', updated_at = clock_timestamp()
                    WHERE tenant_id = ? AND challenge_id = ?
                      AND status = 'ACTIVE'
                      AND expires_at > clock_timestamp()
                    """, tenantId, challengeId);
            if (updated == 1) {
                return result(VerificationStatus.VERIFIED,
                        snapshot.maxAttempts() - snapshot.attempts());
            }
            return expireLockedChallenge(tenantId, challengeId);
        }

        int attempts = snapshot.attempts() + 1;
        boolean locked = attempts >= snapshot.maxAttempts();
        int updated = jdbcTemplate.update("""
                UPDATE otp_management.otp_challenges
                SET attempts = ?,
                    status = ?,
                    updated_at = clock_timestamp()
                WHERE tenant_id = ? AND challenge_id = ?
                  AND status = 'ACTIVE'
                  AND expires_at > clock_timestamp()
                """, attempts, locked ? "LOCKED" : "ACTIVE", tenantId, challengeId);
        if (updated == 1) {
            return result(locked ? VerificationStatus.LOCKED : VerificationStatus.INVALID_CODE,
                    snapshot.maxAttempts() - attempts);
        }
        return expireLockedChallenge(tenantId, challengeId);
    }

    public void lockSlot(UUID tenantId, byte[] scopeHash) {
        jdbcTemplate.update("""
                INSERT INTO otp_management.otp_challenge_slots (tenant_id, scope_hash)
                VALUES (?, ?)
                ON CONFLICT (tenant_id, scope_hash) DO NOTHING
                """, tenantId, scopeHash);
        jdbcTemplate.queryForObject("""
                SELECT tenant_id
                FROM otp_management.otp_challenge_slots
                WHERE tenant_id = ? AND scope_hash = ?
                FOR UPDATE
                """, UUID.class, tenantId, scopeHash);
    }

    public void expireOldChallenges(UUID tenantId, byte[] scopeHash) {
        jdbcTemplate.update("""
                UPDATE otp_management.otp_challenges
                SET status = 'EXPIRED', updated_at = clock_timestamp()
                WHERE tenant_id = ?
                  AND scope_hash = ?
                  AND status = 'ACTIVE'
                  AND expires_at <= clock_timestamp()
                """, tenantId, scopeHash);
    }

    public boolean hasActiveChallenge(UUID tenantId, byte[] scopeHash) {
        Boolean exists = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM otp_management.otp_challenges
                    WHERE tenant_id = ?
                      AND scope_hash = ?
                      AND status = 'ACTIVE'
                      AND expires_at > clock_timestamp()
                )
                """, Boolean.class, tenantId, scopeHash);
        return Boolean.TRUE.equals(exists);
    }

    public void insertChallenge(
            UUID challengeId,
            UUID tenantId,
            byte[] scopeHash,
            ChallengePurpose purpose,
            DeliveryChannel channel,
            byte[] destinationHash,
            byte[] otpMac,
            String hmacKeyId,
            ChallengePolicy policy,
            Instant expiresAt) {
        jdbcTemplate.update("""
                INSERT INTO otp_management.otp_challenges (
                    challenge_id, tenant_id, scope_hash, purpose, channel,
                    destination_hash, otp_hmac, hmac_key_id, policy_version,
                    status, attempts, max_attempts, expires_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 0, ?, ?)
                """, challengeId, tenantId, scopeHash, purpose.name(), channel.name(),
                destinationHash, otpMac, hmacKeyId, policy.version(),
                policy.maxAttempts(), Timestamp.from(expiresAt));
    }

    public void updateSlot(UUID challengeId, UUID tenantId, byte[] scopeHash, Instant expiresAt) {
        int updated = jdbcTemplate.update("""
                UPDATE otp_management.otp_challenge_slots
                SET current_challenge_id = ?,
                    current_expires_at = ?,
                    last_issued_at = clock_timestamp(),
                    updated_at = clock_timestamp()
                WHERE tenant_id = ? AND scope_hash = ?
                """, challengeId, Timestamp.from(expiresAt), tenantId, scopeHash);
        if (updated != 1) {
            throw new IllegalStateException("Challenge slot disappeared during creation");
        }
    }

    public void insertOutbox(
            UUID eventId,
            UUID challengeId,
            UUID tenantId,
            DeliveryChannel channel,
            DeliveryPayloadEncryptor.EncryptedPayload encryptedPayload) {
        jdbcTemplate.update("""
                INSERT INTO otp_management.otp_outbox (
                    event_id, aggregate_id, tenant_id, event_type, schema_version,
                    channel, encryption_algorithm, encryption_key_id,
                    payload_nonce, payload_ciphertext, wrapped_dek
                ) VALUES (?, ?, ?, 'OtpDeliveryRequested', 1, ?, ?, ?, ?, ?, ?)
                """, eventId, challengeId, tenantId, channel.name(),
                encryptedPayload.algorithm(), encryptedPayload.keyId(),
                encryptedPayload.nonce(), encryptedPayload.ciphertext(),
                encryptedPayload.wrappedDataKey());
    }

    public void createChallengeAndOutbox(
            UUID challengeId,
            UUID eventId,
            UUID tenantId,
            byte[] scopeHash,
            ChallengePurpose purpose,
            DeliveryChannel channel,
            byte[] destinationHash,
            byte[] otpMac,
            String hmacKeyId,
            ChallengePolicy policy,
            Instant expiresAt,
            DeliveryPayloadEncryptor.EncryptedPayload encryptedPayload) {
        lockSlot(tenantId, scopeHash);
        if (!isExpiryInFuture(expiresAt)) {
            throw new ChallengePreparationExpiredException();
        }
        expireOldChallenges(tenantId, scopeHash);
        if (hasActiveChallenge(tenantId, scopeHash)) {
            throw new ActiveChallengeException();
        }
        insertChallenge(challengeId, tenantId, scopeHash, purpose, channel,
                destinationHash, otpMac, hmacKeyId, policy, expiresAt);
        updateSlot(challengeId, tenantId, scopeHash, expiresAt);
        insertOutbox(eventId, challengeId, tenantId, channel, encryptedPayload);
    }

    private boolean isExpiryInFuture(Instant expiresAt) {
        Boolean inFuture = jdbcTemplate.queryForObject(
                "SELECT ? > clock_timestamp()", Boolean.class, Timestamp.from(expiresAt));
        return Boolean.TRUE.equals(inFuture);
    }

    private VerificationResult expireLockedChallenge(UUID tenantId, UUID challengeId) {
        int updated = jdbcTemplate.update("""
                UPDATE otp_management.otp_challenges
                SET status = 'EXPIRED', updated_at = clock_timestamp()
                WHERE tenant_id = ? AND challenge_id = ?
                  AND status = 'ACTIVE'
                  AND expires_at <= clock_timestamp()
                """, tenantId, challengeId);
        if (updated != 1) {
            throw new IllegalStateException("Challenge state changed while locked for verification");
        }
        return result(VerificationStatus.EXPIRED, 0);
    }

    private static VerificationResult terminalResult(VerificationSnapshot snapshot) {
        return switch (snapshot.status()) {
            case "VERIFIED" -> result(VerificationStatus.ALREADY_VERIFIED, 0);
            case "EXPIRED" -> result(VerificationStatus.EXPIRED, 0);
            case "LOCKED" -> result(VerificationStatus.LOCKED, 0);
            case "INVALIDATED" -> result(VerificationStatus.INVALIDATED, 0);
            default -> throw new IllegalStateException("Unexpected challenge status");
        };
    }

    private static VerificationResult result(VerificationStatus status, int attemptsRemaining) {
        return new VerificationResult(status, attemptsRemaining);
    }

    public record OtpVerificationData(ChallengePurpose purpose, String hmacKeyId, byte[] otpMac) {
        public OtpVerificationData {
            otpMac = otpMac.clone();
        }

        @Override
        public byte[] otpMac() {
            return otpMac.clone();
        }
    }

    private record VerificationSnapshot(String status, int attempts, int maxAttempts, boolean expired) {
    }
}
