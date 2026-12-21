package com.example.otp.security;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

@Component
@Profile({"local", "test", "vault"})
public final class LocalEnvelopeEncryptor implements DeliveryPayloadEncryptor {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String ALGORITHM_ID = "AES-256-GCM";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int DATA_KEY_BITS = 256;

    private final SecretKey localKek;
    private final String keyId;
    private final SecureRandom secureRandom = new SecureRandom();

    public LocalEnvelopeEncryptor(OtpSecurityProperties properties) {
        String encodedKek = properties.localKekBase64();
        if (encodedKek == null || encodedKek.isBlank()) {
            throw new IllegalStateException(
                    "otp.security.local-kek-base64 must be configured for the local profile");
        }
        byte[] kekBytes;
        try {
            kekBytes = Base64.getDecoder().decode(encodedKek);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "otp.security.local-kek-base64 must be valid Base64", exception);
        }
        if (kekBytes.length != 32) {
            throw new IllegalStateException(
                    "otp.security.local-kek-base64 must decode to exactly 32 bytes");
        }
        this.localKek = new SecretKeySpec(kekBytes, "AES");
        this.keyId = Objects.requireNonNullElse(
                properties.localEncryptionKeyId(), "local-development-key");
        if (keyId.isBlank()) {
            throw new IllegalStateException("otp.security.local-encryption-key-id must not be blank");
        }
    }

    @Override
    public String algorithm() {
        return ALGORITHM_ID;
    }

    @Override
    public String keyReference() {
        return keyId;
    }

    @Override
    public EncryptedPayload encrypt(byte[] plaintext, byte[] associatedData) {
        Objects.requireNonNull(plaintext, "plaintext");
        Objects.requireNonNull(associatedData, "associatedData");
        try {
            KeyGenerator keyGenerator = KeyGenerator.getInstance("AES");
            keyGenerator.init(DATA_KEY_BITS, secureRandom);
            SecretKey dataKey = keyGenerator.generateKey();

            byte[] dataNonce = randomNonce();
            byte[] ciphertext = encrypt(dataKey, dataNonce, associatedData, plaintext);

            byte[] wrappingNonce = randomNonce();
            byte[] wrappedKey = encrypt(
                    localKek, wrappingNonce, wrapAssociatedData(associatedData), dataKey.getEncoded());
            byte[] wrappedKeyWithNonce = new byte[wrappingNonce.length + wrappedKey.length];
            System.arraycopy(wrappingNonce, 0, wrappedKeyWithNonce, 0, wrappingNonce.length);
            System.arraycopy(wrappedKey, 0, wrappedKeyWithNonce,
                    wrappingNonce.length, wrappedKey.length);

            return new EncryptedPayload(
                    ALGORITHM_ID, keyId, dataNonce, ciphertext, wrappedKeyWithNonce);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to encrypt local delivery payload", exception);
        }
    }

    private byte[] randomNonce() {
        byte[] nonce = new byte[NONCE_BYTES];
        secureRandom.nextBytes(nonce);
        return nonce;
    }

    private static byte[] encrypt(
            SecretKey key, byte[] nonce, byte[] associatedData, byte[] plaintext)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(associatedData);
        return cipher.doFinal(plaintext);
    }

    private static byte[] wrapAssociatedData(byte[] associatedData) {
        byte[] suffix = ":wrapped-data-key-v1".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] combined = new byte[associatedData.length + suffix.length];
        System.arraycopy(associatedData, 0, combined, 0, associatedData.length);
        System.arraycopy(suffix, 0, combined, associatedData.length, suffix.length);
        return combined;
    }
}
