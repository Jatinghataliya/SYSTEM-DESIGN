package com.example.delivery.consumer;

import com.example.delivery.OutboxEventTestFactory;
import com.example.delivery.services.MalformedOutboxRecordException;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebeziumOutboxRecordParserTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final DebeziumOutboxRecordParser parser = new DebeziumOutboxRecordParser(objectMapper);

    @Test
    void parsesDebeziumCreateRecordIntoVersionedEvent() {
        OtpDeliveryOutboxEvent expected = OutboxEventTestFactory.create(
                objectMapper, "012345", Instant.parse("2026-12-19T13:00:00Z"));

        OtpDeliveryOutboxEvent parsed = parser.parse(
                OutboxEventTestFactory.debeziumRecord(expected)).orElseThrow();

        assertEquals(expected.eventId(), parsed.eventId());
        assertEquals(expected.challengeId(), parsed.challengeId());
        assertEquals(expected.tenantId(), parsed.tenantId());
        assertEquals(expected.schemaVersion(), parsed.schemaVersion());
        assertTrue(java.security.MessageDigest.isEqual(
                expected.payloadCiphertext(), parsed.payloadCiphertext()));
    }

    @Test
    void ignoresUpdatesAndTombstones() {
        assertTrue(parser.parse(null).isEmpty());
        assertTrue(parser.parse("""
                {"before":{},"after":{},"op":"u"}
                """).isEmpty());
    }

    @Test
    void rejectsMalformedCreateRecords() {
        assertThrows(MalformedOutboxRecordException.class,
                () -> parser.parse("""
                        {"after":{"event_id":"not-a-uuid"},"op":"c"}
                        """));
        assertFalse(parser.parse("""
                {"before":{},"after":{},"op":"d"}
                """).isPresent());
    }
}
