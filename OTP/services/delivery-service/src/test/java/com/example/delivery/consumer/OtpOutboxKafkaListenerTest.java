package com.example.delivery.consumer;

import com.example.delivery.OutboxEventTestFactory;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = {
        "delivery.kafka.enabled=true",
        "spring.kafka.consumer.auto-offset-reset=earliest"
})
@ActiveProfiles("test")
@EmbeddedKafka(
        partitions = 1,
        topics = "otp.otp_management.otp_outbox",
        brokerProperties = {"listeners=PLAINTEXT://localhost:0", "port=0"})
class OtpOutboxKafkaListenerTest {

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void clearState() {
        jdbcTemplate.update("DELETE FROM delivery.delivery_events");
    }

    @Test
    void consumesDebeziumRecordAndStoresDeliveryResult() throws Exception {
        OtpDeliveryOutboxEvent event = OutboxEventTestFactory.create(
                objectMapper, "012345", Instant.now().plusSeconds(120));

        kafkaTemplate.send(
                "otp.otp_management.otp_outbox",
                event.eventId().toString(),
                OutboxEventTestFactory.debeziumRecord(event))
                .get(10, TimeUnit.SECONDS);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        String status = null;
        while (System.nanoTime() < deadline) {
            status = jdbcTemplate.query(
                    "SELECT status FROM delivery.delivery_events WHERE event_id = ?",
                    resultSet -> resultSet.next() ? resultSet.getString(1) : null,
                    event.eventId());
            if (status != null) {
                break;
            }
            Thread.sleep(100);
        }

        assertEquals("DELIVERED", status);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT attempts FROM delivery.delivery_events WHERE event_id = ?",
                Integer.class, event.eventId()));
    }
}
