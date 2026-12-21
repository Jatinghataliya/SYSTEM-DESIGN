package com.example.otp.security;

public interface DeliveryPayloadEncryptor {

    String algorithm();

    String keyReference();

    EncryptedPayload encrypt(byte[] plaintext, byte[] associatedData);

    record EncryptedPayload(
            String algorithm,
            String keyId,
            byte[] nonce,
            byte[] ciphertext,
            byte[] wrappedDataKey) {
        public EncryptedPayload {
            nonce = nonce.clone();
            ciphertext = ciphertext.clone();
            wrappedDataKey = wrappedDataKey.clone();
        }

        @Override
        public byte[] nonce() {
            return nonce.clone();
        }

        @Override
        public byte[] ciphertext() {
            return ciphertext.clone();
        }

        @Override
        public byte[] wrappedDataKey() {
            return wrappedDataKey.clone();
        }
    }
}
