package com.example.delivery.provider;

import com.example.delivery.services.DeliveryMessage;
import com.example.delivery.services.OtpMessageProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
@Profile({"local", "test", "vault"})
public final class StubMessageProvider implements OtpMessageProvider {

    private final ConcurrentMap<UUID, String> acceptedEvents = new ConcurrentHashMap<>();

    @Override
    public String send(DeliveryMessage message) {
        return acceptedEvents.computeIfAbsent(message.eventId(), eventId -> "stub-" + eventId);
    }
}
