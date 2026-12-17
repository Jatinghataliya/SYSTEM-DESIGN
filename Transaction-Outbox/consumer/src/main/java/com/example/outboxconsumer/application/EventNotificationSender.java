package com.example.outboxconsumer.application;

public interface EventNotificationSender {
    void send(OrderCreatedEvent event);
}
