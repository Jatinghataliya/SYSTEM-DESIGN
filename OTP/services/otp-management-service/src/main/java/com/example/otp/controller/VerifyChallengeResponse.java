package com.example.otp.controller;

import com.example.otp.domain.VerificationStatus;

public record VerifyChallengeResponse(
        boolean verified,
        VerificationStatus status,
        int attemptsRemaining) {
}
