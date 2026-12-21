package com.example.otp.domain;

public enum VerificationStatus {
    VERIFIED,
    INVALID_CODE,
    EXPIRED,
    LOCKED,
    INVALIDATED,
    ALREADY_VERIFIED
}
