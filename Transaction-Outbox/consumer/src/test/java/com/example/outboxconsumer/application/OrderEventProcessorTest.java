package com.example.outboxconsumer.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;


class OrderEventProcessorTest {
    private final ProcessedEventStore eventStore = mock(ProcessedEventStore.class);
    private final EventNotificationSender notificationSender = mock(EventNotificationSender.class);
    private ObjectMapper objectMapper;
    private final OrderCreatedEvent event = new OrderCreatedEvent(
            UUID.fromString("6f07bf6c-545e-4e16-a4cc-48f8240edbe9"),
            "4a2bb14d-595e-41c5-918a-f51b345f0e2b",
            "Order",
            "OrderCreated",
            1,
            Instant.parse("2026-01-01T10:00:00Z"),
            UUID.fromString("3cb116e8-17a0-4ba2-a555-b7a3a9d94312"),
            new OrderCreatedEvent.Payload(
                    UUID.fromString("4a2bb14d-595e-41c5-918a-f51b345f0e2b"),
                    1001L,
                    new BigDecimal("2500.00"),
                    "CREATED"
            )
    );

    private OrderEventProcessor eventProcessor;
    private String payload;

    @BeforeEach
    void setUp() throws Exception {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        eventProcessor = new OrderEventProcessor(objectMapper, eventStore, notificationSender);
        payload = objectMapper.writeValueAsString(event);
    }

    @Test
    void persistsEventAndSendsNotification() throws Exception {
        when(eventStore.isNotificationSent(event.eventId())).thenReturn(false);

        eventProcessor.process(payload);

        verifyStoredEvent(payload);
        verify(eventStore).recordNotificationAttempt(event.eventId());
        verify(notificationSender).send(any(OrderCreatedEvent.class));
        verify(eventStore).markNotificationSent(event.eventId());
    }

    @Test
    void duplicateAlreadyNotifiedEventDoesNotSendAnotherEmail() throws Exception {
        when(eventStore.isNotificationSent(event.eventId())).thenReturn(true);

        eventProcessor.process(payload);

        verifyStoredEvent(payload);
        verifyNoInteractions(notificationSender);
        verify(eventStore, never()).recordNotificationAttempt(event.eventId());
    }

    @Test
    void unwrapsKafkaConnectSchemaEnvelopeBeforeStoringEvent() throws Exception {
        when(eventStore.isNotificationSent(event.eventId())).thenReturn(false);
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.set("schema", objectMapper.createObjectNode());
        envelope.set("payload", objectMapper.readTree(payload));

        eventProcessor.process(envelope.toString());

        verifyStoredEvent(payload);
        verify(notificationSender).send(any(OrderCreatedEvent.class));
    }

    @Test
    void failedEmailIsRecordedAndPropagatedForKafkaRetry() {
        when(eventStore.isNotificationSent(event.eventId())).thenReturn(false);
        doThrow(new MailSendException("SMTP unavailable"))
                .when(notificationSender).send(any(OrderCreatedEvent.class));

        assertThatThrownBy(() -> eventProcessor.process(payload))
                .isInstanceOf(MailSendException.class);

        verify(eventStore).markNotificationFailed(event.eventId(), "SMTP unavailable");
        verify(eventStore, never()).markNotificationSent(event.eventId());
    }

    private void verifyStoredEvent(String expectedPayload) throws Exception {
        ArgumentCaptor<OrderCreatedEvent> eventCaptor = ArgumentCaptor.forClass(OrderCreatedEvent.class);
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(eventStore).saveIfAbsent(eventCaptor.capture(), payloadCaptor.capture());

        assertThat(eventCaptor.getValue().eventId()).isEqualTo(event.eventId());
        JsonNode expected = objectMapper.readTree(expectedPayload);
        JsonNode stored = objectMapper.readTree(payloadCaptor.getValue());
        assertThat(stored).isEqualTo(expected);
    }
}
