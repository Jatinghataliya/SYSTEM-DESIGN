package com.example.delivery.provider;

import com.example.delivery.services.DeliveryPayloadDecryptor;
import com.example.delivery.services.UnrecoverableDeliveryException;
import com.example.otp.contracts.OtpDeliveryOutboxEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;

@Component
@Profile({"local", "test", "vault"})
public final class LocalEnvelopeDecryptor implements DeliveryPayloadDecryptor {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String ALGORITHM_ID = "AES-256-GCM";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int DATA_KEY_BYTES = 32;
    private static final byte[] WRAP_AAD_SUFFIX =
            ":wrapped-data-key-v1".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    private final SecretKey localKek;
    private final String keyId;

    public LocalEnvelopeDecryptor(
            @Value("${delivery.security.local-kek-base64:}") String encodedKek,
            @Value("${delivery.security.local-encryption-key-id:local-development-key}") String keyId) {
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(encodedKek);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "delivery.security.local-kek-base64 must be valid Base64", exception);
        }
        if (keyBytes.length != DATA_KEY_BYTES) {
            throw new IllegalStateException(
                    "delivery.security.local-kek-base64 must decode to exactly 32 bytes");
        }
        if (keyId.isBlank()) {
            throw new IllegalStateException("delivery.security.local-encryption-key-id must not be blank");
        }
        this.localKek = new SecretKeySpec(keyBytes, "AES");
        this.keyId = keyId;
    }

    @Override
    public byte[] decrypt(OtpDeliveryOutboxEvent event) {
        if (!ALGORITHM_ID.equals(event.encryptionAlgorithm()) || !keyId.equals(event.encryptionKeyId())) {
            throw new UnrecoverableDeliveryException("No local key adapter supports this encryption metadata");
        }
        byte[] wrappedDek = event.wrappedDek();
        byte[] dataNonce = event.payloadNonce();
        if (dataNonce.length != NONCE_BYTES || wrappedDek.length != NONCE_BYTES + DATA_KEY_BYTES + 16) {
            throw new UnrecoverableDeliveryException("Encrypted delivery payload has invalid envelope dimensions");
        }

        byte[] wrappingNonce = Arrays.copyOfRange(wrappedDek, 0, NONCE_BYTES);
        byte[] encryptedDek = Arrays.copyOfRange(wrappedDek, NONCE_BYTES, wrappedDek.length);
        byte[] associatedData = event.associatedData();
        try {
            byte[] dataKey = decrypt(
                    localKek, wrappingNonce, wrapAssociatedData(associatedData), encryptedDek);
            if (dataKey.length != DATA_KEY_BYTES) {
                throw new UnrecoverableDeliveryException("Wrapped delivery key has an invalid length");
            }
            return decrypt(new SecretKeySpec(dataKey, "AES"),
                    dataNonce, associatedData, event.payloadCiphertext());
        } catch (GeneralSecurityException exception) {
            throw new UnrecoverableDeliveryException("Unable to authenticate encrypted delivery payload", exception);
        }
    }

    private static byte[] decrypt(
            SecretKey key, byte[] nonce, byte[] associatedData, byte[] ciphertext)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(associatedData);
        return cipher.doFinal(ciphertext);
    }

    private static byte[] wrapAssociatedData(byte[] associatedData) {
        byte[] combined = Arrays.copyOf(associatedData, associatedData.length + WRAP_AAD_SUFFIX.length);
        System.arraycopy(WRAP_AAD_SUFFIX, 0, combined, associatedData.length, WRAP_AAD_SUFFIX.length);
        return combined;
    }
}
