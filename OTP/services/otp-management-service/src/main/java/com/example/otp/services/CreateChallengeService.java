package com.example.otp.services;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;
import com.example.otp.contracts.OtpDeliveryContract;
import com.example.otp.contracts.OtpDeliveryPayloadV1;
import com.example.otp.repositories.ChallengePolicyRepository;
import com.example.otp.repositories.ChallengeTimeRepository;
import com.example.otp.repositories.IdempotencyRepository;
import com.example.otp.security.DeliveryPayloadEncryptor;
import com.example.otp.security.ScopeHashService;
import com.example.otp.services.exception.TenantPolicyNotFoundException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class CreateChallengeService {

    private static final Pattern E164_PATTERN = Pattern.compile("\\+[1-9][0-9]{7,14}");
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private final ChallengePolicyRepository policyRepository;
    private final ChallengeTimeRepository timeRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final ChallengeRateLimiter rateLimiter;
    private final ChallengePersistenceService persistenceService;
    private final OtpCodeGenerator otpCodeGenerator;
    private final OtpHmacService otpHmacService;
    private final ScopeHashService scopeHashService;
    private final DeliveryPayloadEncryptor payloadEncryptor;
    private final ObjectMapper objectMapper;

    public CreateChallengeService(
            ChallengePolicyRepository policyRepository,
            ChallengeTimeRepository timeRepository,
            IdempotencyRepository idempotencyRepository,
            ChallengeRateLimiter rateLimiter,
            ChallengePersistenceService persistenceService,
            OtpCodeGenerator otpCodeGenerator,
            OtpHmacService otpHmacService,
            ScopeHashService scopeHashService,
            DeliveryPayloadEncryptor payloadEncryptor,
            ObjectMapper objectMapper) {
        this.policyRepository = policyRepository;
        this.timeRepository = timeRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.rateLimiter = rateLimiter;
        this.persistenceService = persistenceService;
        this.otpCodeGenerator = otpCodeGenerator;
        this.otpHmacService = otpHmacService;
        this.scopeHashService = scopeHashService;
        this.payloadEncryptor = payloadEncryptor;
        this.objectMapper = objectMapper;
    }

    public CreateChallengeResult create(CreateChallengeCommand command) {
        String idempotencyKey = validateIdempotencyKey(command.idempotencyKey());
        String userReference = normalizeUserReference(command.userReference());
        String destination = normalizeDestination(command.channel(), command.destination());
        byte[] requestHash = scopeHashService.requestFingerprint(
                command.tenantId(), userReference, command.purpose(), command.channel(), destination);

        var previousResult = idempotencyRepository.findCompleted(
                command.tenantId(), idempotencyKey, requestHash);
        if (previousResult.isPresent()) {
            return previousResult.get();
        }

        ChallengePolicy policy = policyRepository.findEnabled(
                        command.tenantId(), command.purpose(), command.channel())
                .orElseThrow(TenantPolicyNotFoundException::new);
        byte[] scopeHash = scopeHashService.challengeScope(
                command.tenantId(), userReference, command.purpose(), command.channel());
        rateLimiter.checkAndIncrement(
                scopeHash, policy.maxCreateRequests(),
                policy.createRateLimitWindow().getSeconds());

        UUID challengeId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant expiresAt = timeRepository.expiryFromDatabaseTime(policy.expiry());
        String otp = otpCodeGenerator.generate();
        OtpHmacService.HashedOtp hashedOtp = otpHmacService.hash(
                command.tenantId(), challengeId, command.purpose(), otp);
        byte[] associatedData = OtpDeliveryContract.associatedData(
                command.tenantId(), challengeId, eventId, command.channel().name(),
                OtpDeliveryContract.SCHEMA_VERSION,
                payloadEncryptor.keyReference(), payloadEncryptor.algorithm());
        DeliveryPayloadEncryptor.EncryptedPayload encryptedPayload = encryptPayload(
                new OtpDeliveryPayloadV1(
                        OtpDeliveryContract.SCHEMA_VERSION, command.tenantId(), challengeId, eventId,
                        command.purpose().name(), command.channel().name(), destination, otp, expiresAt),
                associatedData);

        PersistChallengeCommand persistCommand = new PersistChallengeCommand(
                command.tenantId(),
                idempotencyKey,
                requestHash,
                challengeId,
                eventId,
                scopeHash,
                command.purpose(),
                command.channel(),
                scopeHashService.destinationHash(destination),
                hashedOtp.mac(),
                hashedOtp.keyId(),
                policy,
                expiresAt,
                encryptedPayload);
        return persistenceService.persist(persistCommand);
    }

    private DeliveryPayloadEncryptor.EncryptedPayload encryptPayload(
            OtpDeliveryPayloadV1 payload, byte[] associatedData) {
        try {
            byte[] plaintext = objectMapper.writeValueAsBytes(payload);
            return payloadEncryptor.encrypt(plaintext, associatedData);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize encrypted delivery payload", exception);
        }
    }

    private static String validateIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.length() > 150) {
            throw new IllegalArgumentException("Idempotency-Key must be between 1 and 150 characters");
        }
        return key;
    }

    private static String normalizeUserReference(String userReference) {
        if (userReference == null || userReference.isBlank()) {
            throw new IllegalArgumentException("User reference must not be blank");
        }
        return userReference.trim();
    }

    private static String normalizeDestination(DeliveryChannel channel, String destination) {
        if (destination == null || destination.isBlank()) {
            throw new IllegalArgumentException("Destination must not be blank");
        }
        String normalized = destination.trim();
        if (channel == DeliveryChannel.SMS && !E164_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("SMS destination must be an E.164 phone number");
        }
        if (channel == DeliveryChannel.EMAIL) {
            if (!EMAIL_PATTERN.matcher(normalized).matches()) {
                throw new IllegalArgumentException("Email destination is invalid");
            }
            int separator = normalized.lastIndexOf('@');
            normalized = normalized.substring(0, separator) + "@"
                    + normalized.substring(separator + 1).toLowerCase(java.util.Locale.ROOT);
        }
        return normalized;
    }
}
