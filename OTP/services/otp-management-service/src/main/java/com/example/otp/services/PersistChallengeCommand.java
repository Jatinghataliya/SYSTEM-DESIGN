package com.example.otp.services;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;
import com.example.otp.security.DeliveryPayloadEncryptor;

import java.time.Instant;
import java.util.UUID;

public record PersistChallengeCommand(
        UUID tenantId,
        String idempotencyKey,
        byte[] requestHash,
        UUID challengeId,
        UUID eventId,
        byte[] scopeHash,
        ChallengePurpose purpose,
        DeliveryChannel channel,
        byte[] destinationHash,
        byte[] otpMac,
        String hmacKeyId,
        ChallengePolicy policy,
        Instant expiresAt,
        DeliveryPayloadEncryptor.EncryptedPayload encryptedPayload) {
}
