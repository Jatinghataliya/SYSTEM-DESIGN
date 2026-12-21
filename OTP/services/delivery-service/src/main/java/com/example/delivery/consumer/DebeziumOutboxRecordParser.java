package com.example.delivery.consumer;

import com.example.delivery.services.MalformedOutboxRecordException;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

@Component
public class DebeziumOutboxRecordParser {

    private final ObjectMapper objectMapper;

    public DebeziumOutboxRecordParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Optional<OtpDeliveryOutboxEvent> parse(String rawRecord) {
        if (rawRecord == null || rawRecord.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(rawRecord);
            JsonNode envelope = root.has("payload") ? root.path("payload") : root;
            String operation = requiredText(envelope, "op");
            if (!"c".equals(operation) && !"r".equals(operation)) {
                return Optional.empty();
            }
            JsonNode after = envelope.path("after");
            if (after.isMissingNode() || after.isNull() || !after.isObject()) {
                throw new MalformedOutboxRecordException("CDC create record has no after row");
            }
            return Optional.of(new OtpDeliveryOutboxEvent(
                    uuid(after, "event_id"),
                    uuid(after, "aggregate_id"),
                    uuid(after, "tenant_id"),
                    requiredText(after, "event_type"),
                    requiredInt(after, "schema_version"),
                    requiredText(after, "channel"),
                    requiredText(after, "encryption_algorithm"),
                    requiredText(after, "encryption_key_id"),
                    binary(after, "payload_nonce"),
                    binary(after, "payload_ciphertext"),
                    binary(after, "wrapped_dek")));
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new MalformedOutboxRecordException("CDC record is not a valid OTP outbox event", exception);
        }
    }

    private static UUID uuid(JsonNode node, String field) {
        try {
            return UUID.fromString(requiredText(node, field));
        } catch (IllegalArgumentException exception) {
            throw new MalformedOutboxRecordException("CDC event has an invalid " + field, exception);
        }
    }

    private static String requiredText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new MalformedOutboxRecordException("CDC event is missing " + field);
        }
        return value.asText();
    }

    private static int requiredInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.canConvertToInt()) {
            throw new MalformedOutboxRecordException("CDC event is missing " + field);
        }
        return value.intValue();
    }

    private static byte[] binary(JsonNode node, String field) {
        String encoded = requiredText(node, field);
        try {
            return Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException exception) {
            throw new MalformedOutboxRecordException("CDC event has invalid encoded " + field, exception);
        }
    }
}
