package com.example.otp.services;

public interface ChallengeRateLimiter {

    void checkAndIncrement(byte[] scopeHash, int maxRequests, long windowSeconds);
}
