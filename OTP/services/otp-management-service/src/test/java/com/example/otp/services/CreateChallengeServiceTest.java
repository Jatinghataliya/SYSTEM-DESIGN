package com.example.otp.services;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;
import com.example.otp.repositories.ChallengePolicyRepository;
import com.example.otp.repositories.ChallengeTimeRepository;
import com.example.otp.repositories.IdempotencyRepository;
import com.example.otp.security.DeliveryPayloadEncryptor;
import com.example.otp.security.OtpHmacKeyProvider;
import com.example.otp.security.ScopeHashService;
import com.example.otp.services.exception.RateLimiterUnavailableException;
import com.example.otp.services.exception.TenantPolicyNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreateChallengeServiceTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final Instant EXPIRES_AT = Instant.parse("2026-12-19T12:00:00Z");
    private static final String DESTINATION = "+14155550123";

    private final ChallengePolicyRepository policyRepository = mock(ChallengePolicyRepository.class);
    private final ChallengeTimeRepository timeRepository = mock(ChallengeTimeRepository.class);
    private final IdempotencyRepository idempotencyRepository = mock(IdempotencyRepository.class);
    private final ChallengeRateLimiter rateLimiter = mock(ChallengeRateLimiter.class);
    private final ChallengePersistenceService persistenceService = mock(ChallengePersistenceService.class);
    private final DeliveryPayloadEncryptor payloadEncryptor = mock(DeliveryPayloadEncryptor.class);
    private final SecretKey hmacKey = new SecretKeySpec(
            "test-only-hmac-key-material-32-bytes".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

    private CreateChallengeService service;

    @BeforeEach
    void setUp() {
        OtpHmacKeyProvider keyProvider = new OtpHmacKeyProvider() {
            @Override
            public ActiveKey getActiveKey() {
                return new ActiveKey("hmac-test-v1", hmacKey);
            }

            @Override
            public SecretKey getKey(String keyId) {
                return "hmac-test-v1".equals(keyId) ? hmacKey : null;
            }
        };
        service = new CreateChallengeService(
                policyRepository,
                timeRepository,
                idempotencyRepository,
                rateLimiter,
                persistenceService,
                new OtpCodeGenerator(),
                new OtpHmacService(keyProvider),
                new ScopeHashService(hmacKey),
                payloadEncryptor,
                new ObjectMapper().findAndRegisterModules());
        when(payloadEncryptor.keyReference()).thenReturn("test-kek-v1");
        when(payloadEncryptor.algorithm()).thenReturn("AES-256-GCM");
        when(payloadEncryptor.encrypt(any(byte[].class), any(byte[].class)))
                .thenReturn(new DeliveryPayloadEncryptor.EncryptedPayload(
                        "AES-256-GCM", "test-kek-v1",
                        new byte[12], new byte[]{1, 2, 3}, new byte[]{4, 5, 6}));
        when(idempotencyRepository.findCompleted(
                any(UUID.class), anyString(), any(byte[].class))).thenReturn(Optional.empty());
        when(policyRepository.findEnabled(
                any(UUID.class), any(ChallengePurpose.class), any(DeliveryChannel.class)))
                .thenReturn(Optional.of(new ChallengePolicy(
                        1, Duration.ofMinutes(5), 5, Duration.ofSeconds(60),
                        10, Duration.ofMinutes(1))));
        when(timeRepository.expiryFromDatabaseTime(Duration.ofMinutes(5))).thenReturn(EXPIRES_AT);
        when(persistenceService.persist(any(PersistChallengeCommand.class)))
                .thenAnswer(invocation -> {
                    PersistChallengeCommand command = invocation.getArgument(0);
                    return new CreateChallengeResult(command.challengeId(), command.expiresAt());
                });
    }

    @Test
    void createHashesOtpAndPassesOnlyEncryptedPayloadToPersistence() {
        CreateChallengeResult result = service.create(command(DESTINATION));

        assertEquals(EXPIRES_AT, result.expiresAt());
        verify(rateLimiter).checkAndIncrement(any(byte[].class), any(Integer.class), any(Long.class));
        ArgumentCaptor<PersistChallengeCommand> commandCaptor =
                ArgumentCaptor.forClass(PersistChallengeCommand.class);
        verify(persistenceService).persist(commandCaptor.capture());
        PersistChallengeCommand persisted = commandCaptor.getValue();
        assertEquals(32, persisted.otpMac().length);
        assertEquals("hmac-test-v1", persisted.hmacKeyId());
        assertEquals("test-kek-v1", persisted.encryptedPayload().keyId());
    }

    @Test
    void idempotentReplayReturnsBeforeRateLimitingOrEncryption() {
        CreateChallengeResult original = new CreateChallengeResult(UUID.randomUUID(), EXPIRES_AT);
        when(idempotencyRepository.findCompleted(
                any(UUID.class), anyString(), any(byte[].class))).thenReturn(Optional.of(original));

        CreateChallengeResult replay = service.create(command(DESTINATION));

        assertEquals(original, replay);
        verify(rateLimiter, never()).checkAndIncrement(any(byte[].class), any(Integer.class), any(Long.class));
        verify(payloadEncryptor, never()).encrypt(any(byte[].class), any(byte[].class));
        verify(persistenceService, never()).persist(any(PersistChallengeCommand.class));
    }

    @Test
    void redisFailureRejectsCreationBeforeEncryptionOrPersistence() {
        doThrow(new RateLimiterUnavailableException(new IllegalStateException("offline")))
                .when(rateLimiter).checkAndIncrement(
                        any(byte[].class), any(Integer.class), any(Long.class));

        assertThrows(RateLimiterUnavailableException.class, () -> service.create(command(DESTINATION)));

        verify(payloadEncryptor, never()).encrypt(any(byte[].class), any(byte[].class));
        verify(persistenceService, never()).persist(any(PersistChallengeCommand.class));
    }

    @Test
    void noEnabledTenantPolicyRejectsCreation() {
        when(policyRepository.findEnabled(
                any(UUID.class), any(ChallengePurpose.class), any(DeliveryChannel.class)))
                .thenReturn(Optional.empty());

        assertThrows(TenantPolicyNotFoundException.class, () -> service.create(command(DESTINATION)));

        verify(rateLimiter, never()).checkAndIncrement(any(byte[].class), any(Integer.class), any(Long.class));
        verify(persistenceService, never()).persist(any(PersistChallengeCommand.class));
    }

    @Test
    void rejectsSmsDestinationThatIsNotE164() {
        assertThrows(IllegalArgumentException.class, () -> service.create(command("4155550123")));

        verify(rateLimiter, never()).checkAndIncrement(any(byte[].class), any(Integer.class), any(Long.class));
        verify(persistenceService, never()).persist(any(PersistChallengeCommand.class));
    }

    private static CreateChallengeCommand command(String destination) {
        return new CreateChallengeCommand(
                TENANT_ID, "request-123", "user-456",
                ChallengePurpose.LOGIN, DeliveryChannel.SMS, destination);
    }
}
