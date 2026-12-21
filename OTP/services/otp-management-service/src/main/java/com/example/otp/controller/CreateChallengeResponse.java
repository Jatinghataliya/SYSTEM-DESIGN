package com.example.otp.controller;

import java.time.Instant;
import java.util.UUID;

public record CreateChallengeResponse(UUID challengeId, Instant expiresAt) {
}
