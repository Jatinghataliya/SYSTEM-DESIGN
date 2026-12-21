package com.example.otp.security;

import javax.crypto.SecretKey;

public interface OtpHmacKeyProvider {

    ActiveKey getActiveKey();

    SecretKey getKey(String keyId);

    record ActiveKey(String keyId, SecretKey key) {
    }
}
