package com.example.outboxconsumer.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class OrderEventProcessor {
    private static final Logger logger = LoggerFactory.getLogger(OrderEventProcessor.class);

    private final ObjectMapper objectMapper;
    private final ProcessedEventStore eventStore;
    private final EventNotificationSender notificationSender;

    public OrderEventProcessor(ObjectMapper objectMapper,
                               ProcessedEventStore eventStore,
                               EventNotificationSender notificationSender) {
        this.objectMapper = objectMapper;
        this.eventStore = eventStore;
        this.notificationSender = notificationSender;
    }

    public void process(String rawPayload) {
        ParsedEvent parsedEvent = deserialize(rawPayload);
        OrderCreatedEvent event = parsedEvent.event();
        validate(event);

        UUID eventId = event.eventId();
        eventStore.saveIfAbsent(event, parsedEvent.payload());
        if (eventStore.isNotificationSent(eventId)) {
            logger.debug("Skipping already-notified outbox event {}", eventId);
            return;
        }

        eventStore.recordNotificationAttempt(eventId);
        try {
            notificationSender.send(event);
        } catch (MailException exception) {
            eventStore.markNotificationFailed(eventId, exception.getMessage());
            throw exception;
        }

        eventStore.markNotificationSent(eventId);
        logger.info("Processed outbox event {}", eventId);
    }

    private ParsedEvent deserialize(String rawPayload) {
        try {
            JsonNode value = objectMapper.readTree(rawPayload);
            if (value == null) {
                throw new IllegalArgumentException("Kafka record has an empty value");
            }
            JsonNode eventValue = value.has("schema") && value.has("payload")
                    ? value.get("payload")
                    : value;
            return new ParsedEvent(
                    objectMapper.treeToValue(eventValue, OrderCreatedEvent.class),
                    eventValue.toString()
            );
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Invalid OrderCreated event JSON", exception);
        }
    }

    private void validate(OrderCreatedEvent event) {
        if (event == null
                || event.eventId() == null
                || !"Order".equals(event.aggregateType())
                || !"OrderCreated".equals(event.eventType())
                || event.aggregateId() == null
                || event.aggregateId().isBlank()
                || event.occurredAt() == null
                || event.payload() == null
                || event.payload().orderId() == null
                || !event.aggregateId().equals(event.payload().orderId().toString())
                || event.payload().customerId() <= 0
                || event.payload().totalAmount() == null
                || event.payload().totalAmount().signum() <= 0
                || event.payload().status() == null
                || event.payload().status().isBlank()) {
            throw new IllegalArgumentException("OrderCreated event is missing required fields");
        }
    }

    private record ParsedEvent(OrderCreatedEvent event, String payload) {
    }
}
