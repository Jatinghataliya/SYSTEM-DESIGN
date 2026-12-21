package com.example.delivery;

import com.example.otp.contracts.OtpDeliveryContract;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import com.example.otp.contracts.OtpDeliveryPayloadV1;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

public final class OutboxEventTestFactory {

    private static final String KEY_ID = "test-kek-v1";
    private static final String ALGORITHM = "AES-256-GCM";
    private static final byte[] KEK = new byte[32];
    private static final SecureRandom RANDOM = new SecureRandom();

    private OutboxEventTestFactory() {
    }

    public static OtpDeliveryOutboxEvent create(
            ObjectMapper objectMapper, String otp, Instant expiresAt) {
        UUID tenantId = UUID.randomUUID();
        UUID challengeId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        String channel = "SMS";
        OtpDeliveryPayloadV1 payload = new OtpDeliveryPayloadV1(
                OtpDeliveryContract.SCHEMA_VERSION,
                tenantId,
                challengeId,
                eventId,
                "LOGIN",
                channel,
                "+14155550123",
                otp,
                expiresAt);
        byte[] associatedData = OtpDeliveryContract.associatedData(
                tenantId, challengeId, eventId, channel,
                OtpDeliveryContract.SCHEMA_VERSION, KEY_ID, ALGORITHM);
        try {
            KeyGenerator keyGenerator = KeyGenerator.getInstance("AES");
            keyGenerator.init(256, RANDOM);
            SecretKey dataKey = keyGenerator.generateKey();
            byte[] dataNonce = nonce();
            byte[] plaintext = objectMapper.writeValueAsBytes(payload);
            byte[] ciphertext = encrypt(dataKey, dataNonce, associatedData, plaintext);

            byte[] wrappingNonce = nonce();
            byte[] wrappedKey = encrypt(new SecretKeySpec(KEK, "AES"), wrappingNonce,
                    appendWrapSuffix(associatedData), dataKey.getEncoded());
            byte[] wrappedDek = new byte[wrappingNonce.length + wrappedKey.length];
            System.arraycopy(wrappingNonce, 0, wrappedDek, 0, wrappingNonce.length);
            System.arraycopy(wrappedKey, 0, wrappedDek, wrappingNonce.length, wrappedKey.length);

            return new OtpDeliveryOutboxEvent(
                    eventId, challengeId, tenantId, OtpDeliveryContract.EVENT_TYPE,
                    OtpDeliveryContract.SCHEMA_VERSION, channel, ALGORITHM, KEY_ID,
                    dataNonce, ciphertext, wrappedDek);
        } catch (GeneralSecurityException | JsonProcessingException exception) {
            throw new IllegalStateException("Unable to create test outbox event", exception);
        }
    }

    public static String debeziumRecord(OtpDeliveryOutboxEvent event) {
        return """
                {
                  "before": null,
                  "after": {
                    "event_id": "%s",
                    "aggregate_id": "%s",
                    "tenant_id": "%s",
                    "event_type": "%s",
                    "schema_version": %d,
                    "channel": "%s",
                    "encryption_algorithm": "%s",
                    "encryption_key_id": "%s",
                    "payload_nonce": "%s",
                    "payload_ciphertext": "%s",
                    "wrapped_dek": "%s"
                  },
                  "op": "c"
                }
                """.formatted(
                event.eventId(), event.challengeId(), event.tenantId(), event.eventType(),
                event.schemaVersion(), event.channel(), event.encryptionAlgorithm(),
                event.encryptionKeyId(),
                Base64.getEncoder().encodeToString(event.payloadNonce()),
                Base64.getEncoder().encodeToString(event.payloadCiphertext()),
                Base64.getEncoder().encodeToString(event.wrappedDek()));
    }

    private static byte[] nonce() {
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        return nonce;
    }

    private static byte[] encrypt(
            SecretKey key, byte[] nonce, byte[] associatedData, byte[] plaintext)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(associatedData);
        return cipher.doFinal(plaintext);
    }

    private static byte[] appendWrapSuffix(byte[] associatedData) {
        byte[] suffix = ":wrapped-data-key-v1".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] result = new byte[associatedData.length + suffix.length];
        System.arraycopy(associatedData, 0, result, 0, associatedData.length);
        System.arraycopy(suffix, 0, result, associatedData.length, suffix.length);
        return result;
    }
}
