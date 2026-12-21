package com.example.delivery.services;

import com.example.delivery.OutboxEventTestFactory;
import com.example.delivery.repositories.DeliveryEventRepository;
import com.example.delivery.repositories.DeliveryEventRepository.ClaimStatus;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class DeliveryEventProcessorTest {

    @Autowired
    private DeliveryEventRepository deliveryEventRepository;

    @Autowired
    private DeliveryPayloadDecryptor payloadDecryptor;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private OtpMessageProvider messageProvider;

    private DeliveryEventProcessor processor;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM delivery.delivery_events");
        processor = new DeliveryEventProcessor(
                deliveryEventRepository,
                payloadDecryptor,
                messageProvider,
                objectMapper,
                clock,
                Duration.ofMinutes(2));
    }

    @Test
    void deliversValidEventOnlyOnceWhenCdcReplaysIt() {
        OtpDeliveryOutboxEvent event = OutboxEventTestFactory.create(
                objectMapper, "012345", clock.instant().plusSeconds(120));
        when(messageProvider.send(any(DeliveryMessage.class))).thenReturn("provider-123");

        processor.process(event);
        processor.process(event);

        assertEquals("DELIVERED", status(event));
        assertEquals(1, attempts(event));
        verify(messageProvider, times(1)).send(any(DeliveryMessage.class));
    }

    @Test
    void expiredOtpIsRecordedWithoutCallingProvider() {
        OtpDeliveryOutboxEvent event = OutboxEventTestFactory.create(
                objectMapper, "012345", clock.instant().minusSeconds(1));

        processor.process(event);

        assertEquals("EXPIRED", status(event));
        assertEquals(1, attempts(event));
        verify(messageProvider, never()).send(any(DeliveryMessage.class));
    }

    @Test
    void providerFailureCanBeRetriedWithoutLosingAttemptHistory() {
        OtpDeliveryOutboxEvent event = OutboxEventTestFactory.create(
                objectMapper, "012345", clock.instant().plusSeconds(120));
        when(messageProvider.send(any(DeliveryMessage.class)))
                .thenThrow(new IllegalStateException("provider unavailable"))
                .thenReturn("provider-123");

        assertThrows(RetryableDeliveryException.class, () -> processor.process(event));
        assertEquals("FAILED", status(event));
        assertEquals(1, attempts(event));

        processor.process(event);

        assertEquals("DELIVERED", status(event));
        assertEquals(2, attempts(event));
        verify(messageProvider, times(2)).send(any(DeliveryMessage.class));
    }

    @Test
    void duplicateWaitsForActiveProcessingLeaseInsteadOfBeingAcknowledged() {
        OtpDeliveryOutboxEvent event = OutboxEventTestFactory.create(
                objectMapper, "012345", clock.instant().plusSeconds(120));
        Instant leaseUntil = clock.instant().plus(Duration.ofMinutes(2));
        deliveryEventRepository.beginProcessing(event, clock.instant(), leaseUntil);

        DeliveryInProgressException exception = assertThrows(
                DeliveryInProgressException.class, () -> processor.process(event));

        assertTrue(Math.abs(Duration.between(leaseUntil, exception.retryAt()).toNanos()) <= 1_000);
        assertTrue(exception.retryAt().isAfter(clock.instant()));
        assertEquals(ClaimStatus.ALREADY_PROCESSING,
                deliveryEventRepository.beginProcessing(event, clock.instant(), leaseUntil).status());
        verify(messageProvider, never()).send(any(DeliveryMessage.class));
    }

    @Test
    void authenticatedPayloadTamperingIsNotDelivered() {
        OtpDeliveryOutboxEvent valid = OutboxEventTestFactory.create(
                objectMapper, "012345", clock.instant().plusSeconds(120));
        byte[] tamperedCiphertext = valid.payloadCiphertext();
        tamperedCiphertext[0] ^= 1;
        OtpDeliveryOutboxEvent tampered = new OtpDeliveryOutboxEvent(
                valid.eventId(), valid.challengeId(), valid.tenantId(), valid.eventType(),
                valid.schemaVersion(), valid.channel(), valid.encryptionAlgorithm(),
                valid.encryptionKeyId(), valid.payloadNonce(), tamperedCiphertext, valid.wrappedDek());

        assertThrows(UnrecoverableDeliveryException.class, () -> processor.process(tampered));
        assertEquals("FAILED", status(tampered));
        verify(messageProvider, never()).send(any(DeliveryMessage.class));
    }

    @Test
    void reusedEventIdWithDifferentContentIsRejected() {
        OtpDeliveryOutboxEvent original = OutboxEventTestFactory.create(
                objectMapper, "012345", clock.instant().plusSeconds(120));
        when(messageProvider.send(any(DeliveryMessage.class))).thenReturn("provider-123");
        processor.process(original);

        byte[] changedCiphertext = original.payloadCiphertext();
        changedCiphertext[0] ^= 1;
        OtpDeliveryOutboxEvent changed = new OtpDeliveryOutboxEvent(
                original.eventId(), original.challengeId(), original.tenantId(), original.eventType(),
                original.schemaVersion(), original.channel(), original.encryptionAlgorithm(),
                original.encryptionKeyId(), original.payloadNonce(), changedCiphertext, original.wrappedDek());

        assertThrows(UnrecoverableDeliveryException.class, () -> processor.process(changed));
        assertEquals("DELIVERED", status(original));
        verify(messageProvider, times(1)).send(any(DeliveryMessage.class));
    }

    private String status(OtpDeliveryOutboxEvent event) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM delivery.delivery_events WHERE event_id = ?",
                String.class, event.eventId());
    }

    private int attempts(OtpDeliveryOutboxEvent event) {
        return jdbcTemplate.queryForObject(
                "SELECT attempts FROM delivery.delivery_events WHERE event_id = ?",
                Integer.class, event.eventId());
    }
}
