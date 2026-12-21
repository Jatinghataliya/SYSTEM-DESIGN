package com.example.delivery.services;

import java.util.UUID;

public record DeliveryMessage(
        UUID eventId,
        UUID tenantId,
        UUID challengeId,
        String channel,
        String destination,
        String otp) {

    @Override
    public String toString() {
        return "DeliveryMessage[eventId=" + eventId + ", payload=redacted]";
    }
}
