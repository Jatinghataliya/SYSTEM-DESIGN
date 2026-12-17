package com.example.outboxconsumer.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderCreatedEvent(
        UUID eventId,
        String aggregateId,
        String aggregateType,
        String eventType,
        int eventVersion,
        Instant occurredAt,
        UUID correlationId,
        Payload payload
) {
    public record Payload(
            UUID orderId,
            long customerId,
            BigDecimal totalAmount,
            String status
    ) {
    }
}
