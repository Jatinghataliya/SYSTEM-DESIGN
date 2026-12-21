package com.example.delivery.integration;

import com.example.otp.contracts.OtpDeliveryContract;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import com.example.delivery.repositories.DeliveryEventRepository;
import com.example.delivery.repositories.DeliveryEventRepository.ClaimStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.sql.init.mode=never"
})
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class DeliveryPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("delivery")
            .withUsername("postgres")
            .withPassword("postgres-test-only");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.flyway.placeholders.deliveryAppRole", POSTGRES::getUsername);
    }

    @Autowired
    private DeliveryEventRepository deliveryEventRepository;

    @Test
    void flywaySchemaSupportsDurableEventDeduplication() {
        OtpDeliveryOutboxEvent event = new OtpDeliveryOutboxEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                OtpDeliveryContract.EVENT_TYPE,
                OtpDeliveryContract.SCHEMA_VERSION,
                "SMS",
                "AES-256-GCM",
                "test-kek-v1",
                new byte[12],
                new byte[] {1, 2, 3},
                new byte[60]);
        Instant now = Instant.now();

        assertEquals(ClaimStatus.STARTED,
                deliveryEventRepository.beginProcessing(event, now, now.plusSeconds(60)).status());
        assertEquals(ClaimStatus.ALREADY_PROCESSING,
                deliveryEventRepository.beginProcessing(event, now, now.plusSeconds(60)).status());

        deliveryEventRepository.markDelivered(event.eventId(), "provider-ref", Instant.now());
        assertEquals(ClaimStatus.ALREADY_TERMINAL,
                deliveryEventRepository.beginProcessing(event, Instant.now(), now.plusSeconds(60)).status());
    }
}
