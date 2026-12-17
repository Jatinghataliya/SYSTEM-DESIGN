package com.example.outboxconsumer.application;

import java.util.UUID;

public interface ProcessedEventStore {
    void saveIfAbsent(OrderCreatedEvent event, String rawPayload);

    boolean isNotificationSent(UUID eventId);

    void recordNotificationAttempt(UUID eventId);

    void markNotificationSent(UUID eventId);

    void markNotificationFailed(UUID eventId, String error);
}
