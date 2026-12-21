package com.example.delivery.services;

import com.example.delivery.repositories.DeliveryEventRepository;
import com.example.delivery.repositories.DeliveryEventRepository.ClaimResult;
import com.example.delivery.repositories.DeliveryEventRepository.ClaimStatus;
import com.example.otp.contracts.OtpDeliveryContract;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import com.example.otp.contracts.OtpDeliveryPayloadV1;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.regex.Pattern;

@Service
@ConditionalOnProperty(name = "delivery.kafka.enabled", havingValue = "true")
public class DeliveryEventProcessor {

    private static final Set<String> SUPPORTED_CHANNELS = Set.of("SMS", "EMAIL");
    private static final Set<String> SUPPORTED_PURPOSES =
            Set.of("LOGIN", "REGISTRATION", "TRANSACTION", "PASSWORD_RESET");
    private static final Pattern OTP_PATTERN = Pattern.compile("[0-9]{6}");

    private final DeliveryEventRepository deliveryEventRepository;
    private final DeliveryPayloadDecryptor payloadDecryptor;
    private final OtpMessageProvider messageProvider;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Duration processingLease;

    public DeliveryEventProcessor(
            DeliveryEventRepository deliveryEventRepository,
            DeliveryPayloadDecryptor payloadDecryptor,
            OtpMessageProvider messageProvider,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${delivery.processing.lease:PT2M}") Duration processingLease) {
        this.deliveryEventRepository = deliveryEventRepository;
        this.payloadDecryptor = payloadDecryptor;
        this.messageProvider = messageProvider;
        this.objectMapper = objectMapper;
        this.clock = clock;
        if (processingLease.isNegative() || processingLease.isZero()) {
            throw new IllegalArgumentException("Delivery processing lease must be positive");
        }
        this.processingLease = processingLease;
    }

    public void process(OtpDeliveryOutboxEvent event) {
        validateEventMetadata(event);
        Instant now = clock.instant();
        ClaimResult claim = deliveryEventRepository.beginProcessing(
                event, now, now.plus(processingLease));
        if (claim.status() == ClaimStatus.ALREADY_TERMINAL) {
            return;
        }
        if (claim.status() == ClaimStatus.ALREADY_PROCESSING) {
            throw new DeliveryInProgressException(claim.retryAt());
        }

        try {
            OtpDeliveryPayloadV1 payload = decryptPayload(event);
            validatePayload(event, payload);
            if (!payload.expiresAt().isAfter(clock.instant())) {
                deliveryEventRepository.markExpired(event.eventId(), clock.instant());
                return;
            }
            String providerReference = messageProvider.send(new DeliveryMessage(
                    event.eventId(),
                    event.tenantId(),
                    event.challengeId(),
                    event.channel(),
                    payload.destination(),
                    payload.otp()));
            if (providerReference == null || providerReference.isBlank()) {
                throw new IllegalStateException("Message provider returned an empty reference");
            }
            deliveryEventRepository.markDelivered(event.eventId(), providerReference, clock.instant());
        } catch (UnrecoverableDeliveryException exception) {
            deliveryEventRepository.markFailed(
                    event.eventId(), exception.getClass().getSimpleName(), clock.instant());
            throw exception;
        } catch (RuntimeException exception) {
            deliveryEventRepository.markFailed(
                    event.eventId(), exception.getClass().getSimpleName(), clock.instant());
            throw new RetryableDeliveryException("OTP message delivery attempt failed", exception);
        }
    }

    private OtpDeliveryPayloadV1 decryptPayload(OtpDeliveryOutboxEvent event) {
        byte[] plaintext = payloadDecryptor.decrypt(event);
        try {
            OtpDeliveryPayloadV1 payload = objectMapper.readValue(plaintext, OtpDeliveryPayloadV1.class);
            if (payload == null) {
                throw new UnrecoverableDeliveryException("Decrypted delivery payload is empty");
            }
            return payload;
        } catch (IOException exception) {
            throw new UnrecoverableDeliveryException(
                    "Decrypted delivery payload does not match the event contract", exception);
        }
    }

    private static void validateEventMetadata(OtpDeliveryOutboxEvent event) {
        if (!OtpDeliveryContract.EVENT_TYPE.equals(event.eventType())
                || event.schemaVersion() != OtpDeliveryContract.SCHEMA_VERSION
                || !SUPPORTED_CHANNELS.contains(event.channel())) {
            throw new UnrecoverableDeliveryException("Unsupported OTP delivery event contract");
        }
    }

    private static void validatePayload(OtpDeliveryOutboxEvent event, OtpDeliveryPayloadV1 payload) {
        if (payload.schemaVersion() != event.schemaVersion()
                || !event.tenantId().equals(payload.tenantId())
                || !event.challengeId().equals(payload.challengeId())
                || !event.eventId().equals(payload.eventId())
                || !event.channel().equals(payload.channel())
                || !SUPPORTED_PURPOSES.contains(payload.purpose())
                || payload.destination() == null
                || payload.destination().isBlank()
                || payload.otp() == null
                || !OTP_PATTERN.matcher(payload.otp()).matches()
                || payload.expiresAt() == null) {
            throw new UnrecoverableDeliveryException("Decrypted delivery payload is invalid");
        }
    }
}
