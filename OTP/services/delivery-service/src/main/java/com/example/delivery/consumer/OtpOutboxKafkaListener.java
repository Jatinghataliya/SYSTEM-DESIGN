package com.example.delivery.consumer;

import com.example.delivery.services.DeliveryEventProcessor;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@ConditionalOnProperty(name = "delivery.kafka.enabled", havingValue = "true")
public class OtpOutboxKafkaListener {

    private final DebeziumOutboxRecordParser parser;
    private final DeliveryEventProcessor eventProcessor;

    public OtpOutboxKafkaListener(
            DebeziumOutboxRecordParser parser,
            DeliveryEventProcessor eventProcessor) {
        this.parser = parser;
        this.eventProcessor = eventProcessor;
    }

    @KafkaListener(
            topics = "${delivery.kafka.topic}",
            groupId = "${delivery.kafka.group-id}",
            containerFactory = "kafkaListenerContainerFactory")
    public void consume(String rawRecord) {
        Optional<OtpDeliveryOutboxEvent> event = parser.parse(rawRecord);
        event.ifPresent(eventProcessor::process);
    }
}
