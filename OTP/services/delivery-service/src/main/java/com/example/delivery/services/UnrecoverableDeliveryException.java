package com.example.delivery.services;

public class UnrecoverableDeliveryException extends RuntimeException {

    public UnrecoverableDeliveryException(String message) {
        super(message);
    }

    public UnrecoverableDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
