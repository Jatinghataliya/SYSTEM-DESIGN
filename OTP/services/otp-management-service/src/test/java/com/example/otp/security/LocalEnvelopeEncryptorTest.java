package com.example.otp.security;

import org.junit.jupiter.api.Test;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LocalEnvelopeEncryptorTest {

    private static final byte[] KEK_BYTES = new byte[32];
    private static final String KEK_BASE64 = Base64.getEncoder().encodeToString(KEK_BYTES);

    @Test
    void encryptsPayloadAndWrapsItsDataKeyWithAuthenticatedContext() throws Exception {
        LocalEnvelopeEncryptor encryptor = encryptor();
        byte[] plaintext = "{\"destination\":\"+14155550123\",\"otp\":\"001234\"}"
                .getBytes(StandardCharsets.UTF_8);
        byte[] aad = "tenant-challenge-event-v1".getBytes(StandardCharsets.UTF_8);

        DeliveryPayloadEncryptor.EncryptedPayload encrypted = encryptor.encrypt(plaintext, aad);
        byte[] wrappedKey = encrypted.wrappedDataKey();
        byte[] wrappingNonce = Arrays.copyOfRange(wrappedKey, 0, 12);
        SecretKey kek = new SecretKeySpec(KEK_BYTES, "AES");
        byte[] dataKeyBytes = decrypt(kek, wrappingNonce, wrapAad(aad),
                Arrays.copyOfRange(wrappedKey, 12, wrappedKey.length));
        byte[] decrypted = decrypt(new SecretKeySpec(dataKeyBytes, "AES"),
                encrypted.nonce(), aad, encrypted.ciphertext());

        assertArrayEquals(plaintext, decrypted);
        assertNotEquals(new String(plaintext, StandardCharsets.UTF_8),
                new String(encrypted.ciphertext(), StandardCharsets.UTF_8));
        assertThrows(AEADBadTagException.class, () -> decrypt(
                new SecretKeySpec(dataKeyBytes, "AES"), encrypted.nonce(),
                "different-context".getBytes(StandardCharsets.UTF_8), encrypted.ciphertext()));
    }

    private static LocalEnvelopeEncryptor encryptor() {
        return new LocalEnvelopeEncryptor(new OtpSecurityProperties(
                null, null, null, KEK_BASE64, "local-test-kek"));
    }

    private static byte[] decrypt(
            SecretKey key, byte[] nonce, byte[] aad, byte[] ciphertext) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(aad);
        return cipher.doFinal(ciphertext);
    }

    private static byte[] wrapAad(byte[] aad) {
        byte[] suffix = ":wrapped-data-key-v1".getBytes(StandardCharsets.UTF_8);
        byte[] combined = Arrays.copyOf(aad, aad.length + suffix.length);
        System.arraycopy(suffix, 0, combined, aad.length, suffix.length);
        return combined;
    }
}
