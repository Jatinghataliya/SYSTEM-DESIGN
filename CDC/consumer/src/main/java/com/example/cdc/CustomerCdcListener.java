package com.example.cdc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import org.springframework.data.redis.core.StringRedisTemplate;

@Component
public class CustomerCdcListener {

    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redisTemplate;

    public CustomerCdcListener(ObjectMapper objectMapper, StringRedisTemplate redisTemplate) {
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
    }

    @KafkaListener(topics = "${app.kafka.topic}")
    public void onMessage(ConsumerRecord<String, String> record, Acknowledgment acknowledgment)
            throws JsonProcessingException {
        String value = record.value();
        if (value == null) {
            acknowledgment.acknowledge();
            return;
        }

        JsonNode event = objectMapper.readTree(value);
        JsonNode payload = event.get("payload");
        if (payload != null && payload.isObject()) {
            event = payload;
        }
        String operation = requiredText(event, "op");
        switch (operation) {
            case "c", "u", "r" -> {
                JsonNode row = requiredRow(event, "after");
                String key = customerKey(row);
                redisTemplate.opsForValue().set(key, row.toString());
            }
            case "d" -> {
                JsonNode row = requiredRow(event, "before");
                redisTemplate.delete(customerKey(row));
            }
            default -> throw new IllegalArgumentException(
                    "Unsupported Debezium operation: " + operation);
        }

        acknowledgment.acknowledge();
    }

    private static JsonNode requiredRow(JsonNode event, String field) {
        JsonNode row = event.get(field);
        if (row == null || !row.isObject()) {
            throw new IllegalArgumentException("Debezium event is missing its " + field + " row");
        }
        return row;
    }

    private static String customerKey(JsonNode row) {
        JsonNode id = row.get("id");
        if (id == null || id.isNull() || !id.isValueNode()) {
            throw new IllegalArgumentException("Customer event row has no valid id");
        }
        return "customer:" + id.asText();
    }

    private static String requiredText(JsonNode event, String field) {
        JsonNode value = event.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException("Debezium event is missing a valid " + field);
        }
        return value.asText();
    }
}
