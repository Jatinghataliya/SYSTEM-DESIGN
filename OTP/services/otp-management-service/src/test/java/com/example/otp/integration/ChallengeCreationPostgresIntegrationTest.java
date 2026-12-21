package com.example.otp.integration;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;
import com.example.otp.services.CreateChallengeCommand;
import com.example.otp.services.CreateChallengeResult;
import com.example.otp.services.CreateChallengeService;
import com.example.otp.services.OtpCodeGenerator;
import com.example.otp.services.VerificationResult;
import com.example.otp.services.VerifyChallengeService;
import com.example.otp.domain.VerificationStatus;
import com.example.otp.services.exception.ActiveChallengeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestPropertySource(properties = {
        "otp.jwt.issuer-uri=https://issuer.test",
        "otp.jwt.jwk-set-uri=https://issuer.test/jwks",
        "otp.jwt.audience=otp-management",
        "otp.security.hmac-key-id=integration-hmac-v1",
        "otp.security.hmac-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "otp.security.scope-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "otp.security.local-kek-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "otp.security.local-encryption-key-id=integration-kek-v1"
})
class ChallengeCreationPostgresIntegrationTest {

    private static final String POSTGRES_PASSWORD = "postgres-test-only";
    private static final String APP_PASSWORD = "otp_test_password";
    private static final UUID TENANT_ID = UUID.fromString("c879a5ac-42a4-4d55-a2aa-9e570d61f29d");
    private static final String DESTINATION = "+14155550123";
    private static final String OTP_CODE = "001234";
    private String userReference;

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("otp_management")
            .withUsername("postgres")
            .withPassword(POSTGRES_PASSWORD)
            .withInitScript("postgres-init.sql");

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
            DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void configureServices(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "otp_app");
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.flyway.placeholders.otpAppRole", () -> "otp_app");
        registry.add("spring.flyway.placeholders.otpCdcRole", () -> "otp_cdc");
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CreateChallengeService createChallengeService;

    @Autowired
    private VerifyChallengeService verifyChallengeService;

    @MockitoBean
    private OtpCodeGenerator otpCodeGenerator;

    @BeforeEach
    void seedTenantAndPolicy() throws Exception {
        org.mockito.Mockito.when(otpCodeGenerator.generate()).thenReturn(OTP_CODE);
        withAdminConnection(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM otp_management.otp_outbox");
                statement.executeUpdate("DELETE FROM otp_management.otp_idempotency");
                statement.executeUpdate("DELETE FROM otp_management.otp_challenge_slots");
                statement.executeUpdate("DELETE FROM otp_management.otp_challenges");
                statement.executeUpdate("DELETE FROM otp_management.otp_policies");
                statement.executeUpdate("DELETE FROM otp_management.otp_tenants");
            }
            try (PreparedStatement tenant = connection.prepareStatement("""
                    INSERT INTO otp_management.otp_tenants (tenant_id, tenant_name)
                    VALUES (?, 'integration-test')
                    """)) {
                tenant.setObject(1, TENANT_ID);
                tenant.executeUpdate();
            }
            try (PreparedStatement policy = connection.prepareStatement("""
                    INSERT INTO otp_management.otp_policies (
                        policy_id, tenant_id, purpose, channel, expiry_seconds,
                        max_attempts, resend_cooldown_seconds, create_rate_limit_max,
                        create_rate_limit_window_seconds, policy_version
                    ) VALUES (?, ?, 'LOGIN', 'SMS', 300, 5, 60, 10, 60, 1)
                    """)) {
                policy.setObject(1, UUID.randomUUID());
                policy.setObject(2, TENANT_ID);
                policy.executeUpdate();
            }
        });
        userReference = UUID.randomUUID().toString();
    }

    @Test
    void flywayMigrationAndChallengeOutboxTransactionRunOnPostgres() throws Exception {
        MvcResult first = create("idempotency-create-1", DESTINATION)
                .andExpect(status().isCreated())
                .andReturn();
        String firstChallengeId = jsonValue(first, "challengeId");

        MvcResult replay = create("idempotency-create-1", DESTINATION)
                .andExpect(status().isCreated())
                .andReturn();

        assertEquals(firstChallengeId, jsonValue(replay, "challengeId"));
        assertEquals(1, count("otp_challenges"));
        assertEquals(1, count("otp_outbox"));
        assertEquals(1, count("otp_idempotency"));
        assertEquals(1, count("otp_challenge_slots"));

        byte[] ciphertext = jdbcTemplate.queryForObject(
                "SELECT payload_ciphertext FROM otp_management.otp_outbox",
                byte[].class);
        assertFalse(contains(ciphertext, DESTINATION.getBytes(StandardCharsets.UTF_8)));
        assertEquals("AES-256-GCM", jdbcTemplate.queryForObject(
                "SELECT encryption_algorithm FROM otp_management.otp_outbox", String.class));

        verify(UUID.fromString(firstChallengeId), OTP_CODE)
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.verified").value(true))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.status").value("VERIFIED"));
    }

    @Test
    void wrongCodesIncrementAttemptsAndLockAtPolicyLimit() throws Exception {
        String challengeId = create("idempotency-verify-lock", DESTINATION)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(challengeId).get("challengeId").asText());

        for (int attempt = 1; attempt <= 5; attempt++) {
            MvcResult result = verify(id, "999999")
                    .andExpect(status().isOk())
                    .andReturn();
            assertEquals(attempt == 5 ? "LOCKED" : "INVALID_CODE",
                    jsonValue(result, "status"));
            assertEquals(Integer.toString(5 - attempt), jsonValue(result, "attemptsRemaining"));
        }

        verify(id, OTP_CODE)
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.status").value("LOCKED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.verified").value(false));
        assertEquals(5, jdbcTemplate.queryForObject(
                "SELECT attempts FROM otp_management.otp_challenges WHERE challenge_id = ?",
                Integer.class, id));
        assertEquals("LOCKED", jdbcTemplate.queryForObject(
                "SELECT status FROM otp_management.otp_challenges WHERE challenge_id = ?",
                String.class, id));
    }

    @Test
    void expiredChallengeCannotBeVerified() throws Exception {
        MvcResult created = create("idempotency-verify-expired", DESTINATION)
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(jsonValue(created, "challengeId"));
        jdbcTemplate.update("""
                UPDATE otp_management.otp_challenges
                SET expires_at = clock_timestamp() - INTERVAL '1 second'
                WHERE challenge_id = ?
                """, id);

        verify(id, OTP_CODE)
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.status").value("EXPIRED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.verified").value(false));
        assertEquals("EXPIRED", jdbcTemplate.queryForObject(
                "SELECT status FROM otp_management.otp_challenges WHERE challenge_id = ?",
                String.class, id));
    }

    @Test
    void challengeIsNotVisibleAcrossTenants() throws Exception {
        MvcResult created = create("idempotency-verify-tenant", DESTINATION)
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(jsonValue(created, "challengeId"));

        mockMvc.perform(post("/api/v1/challenges/{challengeId}/verify", id)
                        .with(jwtForTenant(UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"999999"}
                                """))
                .andExpect(status().isNotFound());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT attempts FROM otp_management.otp_challenges WHERE challenge_id = ?",
                Integer.class, id));
    }

    @Test
    void concurrentCorrectVerificationsCanOnlyVerifyOnce() throws Exception {
        MvcResult created = create("idempotency-verify-race", DESTINATION)
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(jsonValue(created, "challengeId"));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<VerificationResult>> requests = new ArrayList<>();
            for (int attempt = 0; attempt < 2; attempt++) {
                requests.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent test did not start");
                    }
                    return verifyChallengeService.verify(TENANT_ID, id, OTP_CODE);
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            List<VerificationStatus> statuses = new ArrayList<>();
            for (Future<VerificationResult> request : requests) {
                statuses.add(request.get(30, TimeUnit.SECONDS).status());
            }
            assertEquals(1, statuses.stream().filter(s -> s == VerificationStatus.VERIFIED).count());
            assertEquals(1, statuses.stream()
                    .filter(s -> s == VerificationStatus.ALREADY_VERIFIED).count());
            assertNotNull(jdbcTemplate.queryForObject(
                    "SELECT challenge_id FROM otp_management.otp_challenges "
                            + "WHERE challenge_id = ? AND status = 'VERIFIED'",
                    UUID.class, id));
            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT attempts FROM otp_management.otp_challenges WHERE challenge_id = ?",
                    Integer.class, id));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentWrongCodesCannotExceedAttemptLimit() throws Exception {
        MvcResult created = create("idempotency-verify-wrong-race", DESTINATION)
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(jsonValue(created, "challengeId"));
        ExecutorService executor = Executors.newFixedThreadPool(8);
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<VerificationResult>> requests = new ArrayList<>();
            for (int attempt = 0; attempt < 8; attempt++) {
                requests.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent test did not start");
                    }
                    return verifyChallengeService.verify(TENANT_ID, id, "999999");
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            for (Future<VerificationResult> request : requests) {
                request.get(30, TimeUnit.SECONDS);
            }
            assertEquals(5, jdbcTemplate.queryForObject(
                    "SELECT attempts FROM otp_management.otp_challenges WHERE challenge_id = ?",
                    Integer.class, id));
            assertEquals("LOCKED", jdbcTemplate.queryForObject(
                    "SELECT status FROM otp_management.otp_challenges WHERE challenge_id = ?",
                    String.class, id));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void activeChallengeAndIdempotencyConflictAreRejected() throws Exception {
        create("idempotency-create-2", DESTINATION)
                .andExpect(status().isCreated());

        create("idempotency-create-3", DESTINATION)
                .andExpect(status().isConflict());
        create("idempotency-create-2", "+14155550124")
                .andExpect(status().isConflict());

        assertEquals(1, count("otp_challenges"));
        assertEquals(1, count("otp_outbox"));
    }

    @Test
    void concurrentCreateRequestsSerializeOnThePostgresSlot() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CreateChallengeResult>> requests = new ArrayList<>();
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                String idempotencyKey = "idempotency-race-" + attempt;
                requests.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent test did not start");
                    }
                    return createChallengeService.create(new CreateChallengeCommand(
                            TENANT_ID,
                            idempotencyKey,
                            userReference,
                            ChallengePurpose.LOGIN,
                            DeliveryChannel.SMS,
                            DESTINATION));
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            int successes = 0;
            int activeConflicts = 0;
            for (Future<CreateChallengeResult> request : requests) {
                try {
                    request.get(30, TimeUnit.SECONDS);
                    successes++;
                } catch (ExecutionException exception) {
                    if (exception.getCause() instanceof ActiveChallengeException) {
                        activeConflicts++;
                    } else {
                        throw exception;
                    }
                }
            }

            assertEquals(1, successes);
            assertEquals(1, activeConflicts);
            assertEquals(1, count("otp_challenges"));
            assertEquals(1, count("otp_outbox"));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void challengeAndIdempotencyRowsRollbackWhenOutboxInsertFails() throws Exception {
        withAdminConnection(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("""
                        CREATE OR REPLACE FUNCTION otp_management.fail_outbox_for_test()
                        RETURNS trigger LANGUAGE plpgsql AS $$
                        BEGIN
                            RAISE EXCEPTION 'intentional integration test failure';
                        END;
                        $$
                        """);
                statement.execute("""
                        CREATE TRIGGER fail_outbox_for_test
                        BEFORE INSERT ON otp_management.otp_outbox
                        FOR EACH ROW EXECUTE FUNCTION otp_management.fail_outbox_for_test()
                        """);
            }
        });

        try {
            create("idempotency-rollback-1", DESTINATION)
                    .andExpect(status().isServiceUnavailable());
            assertEquals(0, count("otp_challenges"));
            assertEquals(0, count("otp_outbox"));
            assertEquals(0, count("otp_idempotency"));
            assertEquals(0, count("otp_challenge_slots"));
        } finally {
            withAdminConnection(connection -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("""
                            DROP TRIGGER IF EXISTS fail_outbox_for_test
                                ON otp_management.otp_outbox;
                            DROP FUNCTION IF EXISTS otp_management.fail_outbox_for_test()
                            """);
                }
            });
        }
    }

    private org.springframework.test.web.servlet.ResultActions create(
            String idempotencyKey, String destination) throws Exception {
        return mockMvc.perform(post("/api/v1/challenges")
                .with(jwtForTenant())
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "userReference": "%s",
                          "purpose": "LOGIN",
                          "channel": "SMS",
                          "destination": "%s"
                        }
                        """.formatted(userReference, destination)));
    }

    private org.springframework.test.web.servlet.ResultActions verify(UUID challengeId, String code)
            throws Exception {
        return mockMvc.perform(post("/api/v1/challenges/{challengeId}/verify", challengeId)
                        .with(jwtForVerification())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"%s"}
                                """.formatted(code)));
    }

    private static RequestPostProcessor jwtForTenant() {
        return jwt()
                .jwt(jwt -> jwt.claim("tenant_id", TENANT_ID.toString()))
                .authorities(new SimpleGrantedAuthority("SCOPE_otp.create"));
    }

    private static RequestPostProcessor jwtForTenant(UUID tenantId) {
        return jwt()
                        .jwt(jwt -> jwt.claim("tenant_id", tenantId.toString()))
                        .authorities(new SimpleGrantedAuthority("SCOPE_otp.verify"));
    }

    private static RequestPostProcessor jwtForVerification() {
        return jwtForTenant(TENANT_ID);
    }

    private String jsonValue(MvcResult result, String field) throws Exception {
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(result.getResponse().getContentAsString())
                .get(field)
                .asText();
    }

    private int count(String tableName) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM otp_management." + tableName, Integer.class);
        return count == null ? 0 : count;
    }

    private static boolean contains(byte[] value, byte[] sought) {
        outer:
        for (int start = 0; start <= value.length - sought.length; start++) {
            for (int offset = 0; offset < sought.length; offset++) {
                if (value[start + offset] != sought[offset]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static void withAdminConnection(SqlConnectionWork work) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            work.execute(connection);
        }
    }

    @FunctionalInterface
    private interface SqlConnectionWork {
        void execute(Connection connection) throws Exception;
    }
}
