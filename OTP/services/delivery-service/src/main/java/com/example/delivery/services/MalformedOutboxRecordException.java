package com.example.delivery.services;

public class MalformedOutboxRecordException extends UnrecoverableDeliveryException {

    public MalformedOutboxRecordException(String message) {
        super(message);
    }

    public MalformedOutboxRecordException(String message, Throwable cause) {
        super(message, cause);
    }
}
