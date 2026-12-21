package com.example.otp.contracts;

import java.time.Instant;
import java.util.UUID;

public record OtpDeliveryPayloadV1(
        int schemaVersion,
        UUID tenantId,
        UUID challengeId,
        UUID eventId,
        String purpose,
        String channel,
        String destination,
        String otp,
        Instant expiresAt) {

    @Override
    public String toString() {
        return "OtpDeliveryPayloadV1[redacted]";
    }
}
