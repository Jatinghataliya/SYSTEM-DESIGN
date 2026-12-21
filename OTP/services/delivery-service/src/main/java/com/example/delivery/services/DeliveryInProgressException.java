package com.example.delivery.services;

import java.time.Instant;

public class DeliveryInProgressException extends RetryableDeliveryException {

    private final Instant retryAt;

    public DeliveryInProgressException(Instant retryAt) {
        super("Delivery event is currently being processed");
        this.retryAt = retryAt;
    }

    public Instant retryAt() {
        return retryAt;
    }
}
