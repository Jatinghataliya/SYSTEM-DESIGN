package com.example.otp.services;

import java.time.Instant;
import java.util.UUID;

public record CreateChallengeResult(UUID challengeId, Instant expiresAt) {
}
