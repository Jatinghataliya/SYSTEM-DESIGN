package com.example.otp.services;

import com.example.otp.domain.ChallengePurpose;
import com.example.otp.security.OtpHmacKeyProvider;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

public final class OtpHmacService {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String DOMAIN_SEPARATOR = "otp-verification-v1";
    private static final int MAC_LENGTH = 32;
    private static final Pattern OTP_PATTERN = Pattern.compile("[0-9]{6}");

    private final OtpHmacKeyProvider keyProvider;

    public OtpHmacService(OtpHmacKeyProvider keyProvider) {
        this.keyProvider = Objects.requireNonNull(keyProvider, "keyProvider");
    }

    public HashedOtp hash(UUID tenantId, UUID challengeId, ChallengePurpose purpose, String otp) {
        OtpHmacKeyProvider.ActiveKey activeKey = Objects.requireNonNull(
                keyProvider.getActiveKey(), "active HMAC key");
        validateKeyId(activeKey.keyId());
        SecretKey key = requireKey(activeKey.key());
        return new HashedOtp(activeKey.keyId(),
                calculateMac(key, tenantId, challengeId, purpose, otp));
    }

    public boolean matches(
            String keyId,
            UUID tenantId,
            UUID challengeId,
            ChallengePurpose purpose,
            String otp,
            byte[] expectedMac) {
        validateKeyId(keyId);
        Objects.requireNonNull(expectedMac, "expectedMac");
        if (expectedMac.length != MAC_LENGTH) {
            throw new IllegalArgumentException("Expected OTP MAC must be 32 bytes");
        }
        SecretKey key = requireKey(keyProvider.getKey(keyId));
        byte[] actualMac = calculateMac(key, tenantId, challengeId, purpose, otp);
        return MessageDigest.isEqual(expectedMac, actualMac);
    }

    private static SecretKey requireKey(SecretKey key) {
        if (key == null) {
            throw new IllegalStateException("HMAC key is unavailable");
        }
        return key;
    }

    private byte[] calculateMac(
            SecretKey key,
            UUID tenantId,
            UUID challengeId,
            ChallengePurpose purpose,
            String otp) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(challengeId, "challengeId");
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(otp, "otp");
        if (!OTP_PATTERN.matcher(otp).matches()) {
            throw new IllegalArgumentException("OTP must contain exactly six digits");
        }

        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            updateField(mac, DOMAIN_SEPARATOR);
            updateField(mac, tenantId.toString());
            updateField(mac, challengeId.toString());
            updateField(mac, purpose.name());
            updateField(mac, otp);
            return mac.doFinal();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to calculate OTP verification MAC", exception);
        }
    }

    private static void updateField(Mac mac, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        mac.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        mac.update(bytes);
    }

    private static void validateKeyId(String keyId) {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("HMAC key provider returned an invalid key ID");
        }
    }

    public static final class HashedOtp {
        private final String keyId;
        private final byte[] mac;

        public HashedOtp(String keyId, byte[] mac) {
            validateKeyId(keyId);
            this.keyId = keyId;
            this.mac = Objects.requireNonNull(mac, "mac").clone();
            if (this.mac.length != MAC_LENGTH) {
                throw new IllegalArgumentException("OTP MAC must be 32 bytes");
            }
        }

        public String keyId() {
            return keyId;
        }

        public byte[] mac() {
            return mac.clone();
        }
    }
}
