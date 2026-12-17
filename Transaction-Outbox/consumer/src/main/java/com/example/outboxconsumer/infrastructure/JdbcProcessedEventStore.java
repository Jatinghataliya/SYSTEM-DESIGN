package com.example.outboxconsumer.infrastructure;

import com.example.outboxconsumer.application.OrderCreatedEvent;
import com.example.outboxconsumer.application.ProcessedEventStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.ZoneOffset;
import java.util.UUID;

@Repository
public class JdbcProcessedEventStore implements ProcessedEventStore {
    private final JdbcTemplate jdbcTemplate;

    public JdbcProcessedEventStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void saveIfAbsent(OrderCreatedEvent event, String rawPayload) {
        jdbcTemplate.update("""
                INSERT INTO processed_events (
                    event_id, event_type, aggregate_id, customer_id, payload, occurred_at
                ) VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?)
                ON CONFLICT (event_id) DO NOTHING
                """,
                event.eventId(),
                event.eventType(),
                event.aggregateId(),
                event.payload().customerId(),
                rawPayload,
                event.occurredAt().atOffset(ZoneOffset.UTC)
        );
    }

    @Override
    public boolean isNotificationSent(UUID eventId) {
        Boolean sent = jdbcTemplate.queryForObject(
                "SELECT notification_status = 'SENT' FROM processed_events WHERE event_id = ?",
                Boolean.class,
                eventId
        );
        if (sent == null) {
            throw new IllegalStateException("Processed event was not stored: " + eventId);
        }
        return sent;
    }

    @Override
    public void recordNotificationAttempt(UUID eventId) {
        requireOneRow(jdbcTemplate.update("""
                UPDATE processed_events
                SET notification_attempts = notification_attempts + 1,
                    notification_last_error = NULL
                WHERE event_id = ? AND notification_status <> 'SENT'
                """, eventId), eventId);
    }

    @Override
    public void markNotificationSent(UUID eventId) {
        requireOneRow(jdbcTemplate.update("""
                UPDATE processed_events
                SET notification_status = 'SENT',
                    notification_last_error = NULL,
                    notified_at = CURRENT_TIMESTAMP
                WHERE event_id = ?
                """, eventId), eventId);
    }

    @Override
    public void markNotificationFailed(UUID eventId, String error) {
        requireOneRow(jdbcTemplate.update("""
                UPDATE processed_events
                SET notification_status = 'PENDING',
                    notification_last_error = ?
                WHERE event_id = ?
                """, error, eventId), eventId);
    }

    private void requireOneRow(int updatedRows, UUID eventId) {
        if (updatedRows != 1) {
            throw new IllegalStateException("Could not update notification state for event " + eventId);
        }
    }
}
