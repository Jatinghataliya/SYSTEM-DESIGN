package com.example.otp.contracts;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.UUID;

public record OtpDeliveryOutboxEvent(
        UUID eventId,
        UUID challengeId,
        UUID tenantId,
        String eventType,
        int schemaVersion,
        String channel,
        String encryptionAlgorithm,
        String encryptionKeyId,
        byte[] payloadNonce,
        byte[] payloadCiphertext,
        byte[] wrappedDek) {

    public OtpDeliveryOutboxEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(challengeId, "challengeId");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(encryptionAlgorithm, "encryptionAlgorithm");
        Objects.requireNonNull(encryptionKeyId, "encryptionKeyId");
        payloadNonce = Objects.requireNonNull(payloadNonce, "payloadNonce").clone();
        payloadCiphertext = Objects.requireNonNull(payloadCiphertext, "payloadCiphertext").clone();
        wrappedDek = Objects.requireNonNull(wrappedDek, "wrappedDek").clone();
    }

    @Override
    public byte[] payloadNonce() {
        return payloadNonce.clone();
    }

    @Override
    public byte[] payloadCiphertext() {
        return payloadCiphertext.clone();
    }

    @Override
    public byte[] wrappedDek() {
        return wrappedDek.clone();
    }

    public byte[] associatedData() {
        return OtpDeliveryContract.associatedData(
                tenantId, challengeId, eventId, channel, schemaVersion,
                encryptionKeyId, encryptionAlgorithm);
    }

    public byte[] fingerprint() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            update(digest, eventId.toString());
            update(digest, challengeId.toString());
            update(digest, tenantId.toString());
            update(digest, eventType);
            digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(schemaVersion).array());
            update(digest, channel);
            update(digest, encryptionAlgorithm);
            update(digest, encryptionKeyId);
            update(digest, payloadNonce);
            update(digest, payloadCiphertext);
            update(digest, wrappedDek);
            return digest.digest();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static void update(MessageDigest digest, String value) {
        update(digest, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void update(MessageDigest digest, byte[] value) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value.length).array());
        digest.update(value);
    }

    @Override
    public String toString() {
        return "OtpDeliveryOutboxEvent[eventId=" + eventId + ", payload=redacted]";
    }
}
