package com.example.otp.services;

import com.example.otp.domain.VerificationStatus;

public record VerificationResult(VerificationStatus status, int attemptsRemaining) {

    public VerificationResult {
        if (status == null || attemptsRemaining < 0) {
            throw new IllegalArgumentException("Invalid verification result");
        }
    }

    public boolean verified() {
        return status == VerificationStatus.VERIFIED;
    }
}
