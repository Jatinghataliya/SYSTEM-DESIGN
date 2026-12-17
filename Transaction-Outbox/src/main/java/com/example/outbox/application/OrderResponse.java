package com.example.outbox.application;

import java.util.UUID;

public record OrderResponse(UUID orderId, String status) {
}
