package com.example.otp.services.exception;

public class RateLimiterUnavailableException extends RuntimeException {

    public RateLimiterUnavailableException(Throwable cause) {
        super(cause);
    }
}
