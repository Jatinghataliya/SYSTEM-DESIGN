package com.example.otp.services;

import java.time.Duration;

public record ChallengePolicy(
        int version,
        Duration expiry,
        int maxAttempts,
        Duration resendCooldown,
        int maxCreateRequests,
        Duration createRateLimitWindow) {
    public ChallengePolicy {
        if (version < 1 || expiry == null || expiry.getNano() != 0
                || expiry.getSeconds() < 30 || expiry.getSeconds() > 900
                || maxAttempts < 1 || maxAttempts > 10
                || resendCooldown == null || resendCooldown.getNano() != 0
                || resendCooldown.getSeconds() < 30
                || maxCreateRequests < 1 || createRateLimitWindow == null
                || createRateLimitWindow.getNano() != 0 || createRateLimitWindow.getSeconds() < 1) {
            throw new IllegalArgumentException("Invalid challenge policy");
        }
    }
}
