package com.example.outboxconsumer.messaging;

import com.example.outboxconsumer.application.OrderEventProcessor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class OrderCreatedEventListener {
    private final OrderEventProcessor eventProcessor;

    public OrderCreatedEventListener(OrderEventProcessor eventProcessor) {
        this.eventProcessor = eventProcessor;
    }

    @KafkaListener(topics = "${app.kafka.topic}")
    public void onMessage(String payload) {
        eventProcessor.process(payload);
    }
}
