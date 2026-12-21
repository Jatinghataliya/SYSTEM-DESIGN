package com.example.otp.services;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;

import java.util.UUID;

public record CreateChallengeCommand(
        UUID tenantId,
        String idempotencyKey,
        String userReference,
        ChallengePurpose purpose,
        DeliveryChannel channel,
        String destination) {

    @Override
    public String toString() {
        return "CreateChallengeCommand[redacted]";
    }
}
