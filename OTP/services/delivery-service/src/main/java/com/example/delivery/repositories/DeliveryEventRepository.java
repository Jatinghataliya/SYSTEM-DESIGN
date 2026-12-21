package com.example.delivery.repositories;

import com.example.delivery.services.UnrecoverableDeliveryException;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Repository
public class DeliveryEventRepository {

    private final JdbcTemplate jdbcTemplate;

    public DeliveryEventRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public ClaimResult beginProcessing(
            OtpDeliveryOutboxEvent event, Instant now, Instant leaseUntil) {
        StoredEvent stored = findStoredEvent(event.eventId());
        if (stored == null) {
            jdbcTemplate.update("""
                INSERT INTO delivery.delivery_events (
                    event_id, challenge_id, tenant_id, event_type, schema_version,
                    channel, event_fingerprint, status
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'NEW')
                """, event.eventId(), event.challengeId(), event.tenantId(), event.eventType(),
                    event.schemaVersion(), event.channel(), event.fingerprint());
            stored = new StoredEvent(event.fingerprint(), "NEW", null);
        }
        if (!MessageDigest.isEqual(stored.fingerprint(), event.fingerprint())) {
            throw new UnrecoverableDeliveryException("CDC event ID was reused with different content");
        }
        if ("DELIVERED".equals(stored.status()) || "EXPIRED".equals(stored.status())) {
            return new ClaimResult(ClaimStatus.ALREADY_TERMINAL, null);
        }
        if ("PROCESSING".equals(stored.status())
                && stored.leaseUntil() != null
                && stored.leaseUntil().isAfter(now)) {
            return new ClaimResult(ClaimStatus.ALREADY_PROCESSING, stored.leaseUntil());
        }

        int updated = jdbcTemplate.update("""
                UPDATE delivery.delivery_events
                SET status = 'PROCESSING',
                    attempts = attempts + 1,
                    processing_lease_until = ?,
                    failure_type = NULL,
                    updated_at = ?
                WHERE event_id = ?
                """, Timestamp.from(leaseUntil), Timestamp.from(now), event.eventId());
        if (updated != 1) {
            throw new IllegalStateException("Delivery event could not be claimed");
        }
        return new ClaimResult(ClaimStatus.STARTED, null);
    }

    private StoredEvent findStoredEvent(UUID eventId) {
        return jdbcTemplate.query("""
                SELECT event_fingerprint, status, processing_lease_until
                FROM delivery.delivery_events
                WHERE event_id = ?
                FOR UPDATE
                """, resultSet -> resultSet.next()
                ? new StoredEvent(
                        resultSet.getBytes("event_fingerprint"),
                        resultSet.getString("status"),
                        timestampToInstant(resultSet.getTimestamp("processing_lease_until")))
                : null, eventId);
    }

    @Transactional
    public void markDelivered(UUID eventId, String providerReference, Instant now) {
        int updated = jdbcTemplate.update("""
                UPDATE delivery.delivery_events
                SET status = 'DELIVERED',
                    processing_lease_until = NULL,
                    provider_reference = ?,
                    failure_type = NULL,
                    updated_at = ?
                WHERE event_id = ? AND status = 'PROCESSING'
                """, providerReference, Timestamp.from(now), eventId);
        requireOne(updated, "Delivery event could not be marked delivered");
    }

    @Transactional
    public void markExpired(UUID eventId, Instant now) {
        int updated = jdbcTemplate.update("""
                UPDATE delivery.delivery_events
                SET status = 'EXPIRED',
                    processing_lease_until = NULL,
                    failure_type = NULL,
                    updated_at = ?
                WHERE event_id = ? AND status = 'PROCESSING'
                """, Timestamp.from(now), eventId);
        requireOne(updated, "Expired delivery event could not be recorded");
    }

    @Transactional
    public void markFailed(UUID eventId, String failureType, Instant now) {
        int updated = jdbcTemplate.update("""
                UPDATE delivery.delivery_events
                SET status = 'FAILED',
                    processing_lease_until = NULL,
                    failure_type = ?,
                    updated_at = ?
                WHERE event_id = ? AND status = 'PROCESSING'
                """, failureType, Timestamp.from(now), eventId);
        requireOne(updated, "Failed delivery event could not be recorded");
    }

    private static Instant timestampToInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static void requireOne(int updated, String message) {
        if (updated != 1) {
            throw new IllegalStateException(message);
        }
    }

    public enum ClaimStatus {
        STARTED,
        ALREADY_TERMINAL,
        ALREADY_PROCESSING
    }

    public record ClaimResult(ClaimStatus status, Instant retryAt) {
    }

    private record StoredEvent(byte[] fingerprint, String status, Instant leaseUntil) {
    }
}
